package dev.parkerlemery.tracker.auth;

import java.time.Clock;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.common.PasswordPolicy;

@Service
public class UserService {

	private final UserRepository users;

	private final PasswordEncoder passwordEncoder;

	private final AppProperties properties;

	private final Clock clock;

	UserService(UserRepository users, PasswordEncoder passwordEncoder, AppProperties properties, Clock clock) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.properties = properties;
		this.clock = clock;
	}

	@Transactional
	public User register(String email, String rawPassword, String timezone) {
		return create(email, rawPassword, timezone, false);
	}

	@Transactional
	public User createDemoUser(String email, String rawPassword) {
		return create(email, rawPassword, null, true);
	}

	/**
	 * Makes the demo account's stored password match the configured one, so rotating
	 * {@code APP_DEMO_PASSWORD} takes effect on the next start or reset (the login page always shows
	 * and posts the configured value). Re-encodes only when it differs. Returns whether it changed.
	 */
	@Transactional
	public boolean syncDemoPassword(long userId, String rawPassword) {
		User user = users.findById(userId).orElseThrow(() -> new NotFoundException("User"));
		if (!user.isDemo()) {
			throw new IllegalStateException("The account " + user.getEmail() + " is not a demo account");
		}
		if (rawPassword != null && passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
			return false;
		}
		validatePassword(rawPassword);
		user.changePasswordHash(passwordEncoder.encode(rawPassword));
		// Flush now: the demo reset clears the persistence context right after this call.
		users.flush();
		return true;
	}

	/** The account with this email, ignoring case and surrounding spaces. */
	@Transactional(readOnly = true)
	public Optional<User> findByEmail(String email) {
		if (email == null || email.isBlank()) {
			return Optional.empty();
		}
		return users.findByEmailIgnoreCase(email.strip());
	}

	@Transactional(readOnly = true)
	public ZoneId timezoneOf(long userId) {
		return users.findById(userId)
			.map(user -> ZoneId.of(user.getTimezone()))
			.orElseThrow(() -> new NotFoundException("User"));
	}

	private User create(String email, String rawPassword, String timezone, boolean demo) {
		String normalizedEmail = normalizeEmail(email);
		validatePassword(rawPassword);
		String zone = resolveTimezone(timezone);
		if (users.existsByEmailIgnoreCase(normalizedEmail)) {
			throw new EmailAlreadyRegisteredException();
		}
		User user = new User(normalizedEmail, passwordEncoder.encode(rawPassword), zone, demo, clock.instant());
		try {
			return users.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException ex) {
			// Lost a race with a concurrent registration of the same email (unique lower(email) index).
			throw new EmailAlreadyRegisteredException();
		}
	}

	private static String normalizeEmail(String email) {
		String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
		if (normalized.isEmpty()) {
			throw new BadRequestException("Email is required");
		}
		return normalized;
	}

	private static void validatePassword(String rawPassword) {
		PasswordPolicy.problem(rawPassword).ifPresent(problem -> {
			throw new BadRequestException(problem);
		});
	}

	private String resolveTimezone(String timezone) {
		if (timezone == null || timezone.isBlank()) {
			return properties.defaultTimezone();
		}
		String zone = timezone.trim();
		if (!ZoneId.getAvailableZoneIds().contains(zone)) {
			throw new BadRequestException("Unknown timezone: " + zone);
		}
		return zone;
	}

}

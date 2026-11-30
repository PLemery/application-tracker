package dev.parkerlemery.tracker.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.NotFoundException;

@Service
public class UserService {

	static final int MIN_PASSWORD_LENGTH = 10;

	/** BCrypt only uses the first 72 bytes; Spring Security 7 rejects longer inputs. */
	static final int MAX_PASSWORD_BYTES = 72;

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
		if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
			throw new BadRequestException("Password must be at least " + MIN_PASSWORD_LENGTH + " characters");
		}
		if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
			throw new BadRequestException("Password must be at most " + MAX_PASSWORD_BYTES + " bytes");
		}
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

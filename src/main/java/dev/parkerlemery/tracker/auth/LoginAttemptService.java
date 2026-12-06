package dev.parkerlemery.tracker.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Service;

import dev.parkerlemery.tracker.common.AppProperties;

/**
 * Brute-force protection, shared by the form and the API (both feed it through
 * {@link AuthEventsListener} and check it in {@link LoginThrottlingAuthenticationProvider}):
 * <ul>
 * <li>{@value #MAX_FAILURES} failed sign-ins for one email from one client IP within {@link #WINDOW}
 * lock that pair for {@link #LOCK_DURATION}. Keyed on the IP too, so someone guessing from their
 * own address can't lock the owner out everywhere.</li>
 * <li>{@value #MAX_EMAIL_FAILURES} failures for one email from any IPs within {@link #WINDOW} lock
 * the email everywhere for {@link #LOCK_DURATION}: a backstop against guessing spread over many
 * addresses. It is set high on purpose: anyone can trip it for any email, which locks the owner out,
 * so a low value would make that cheap. Guessing stays bounded anyway: each attempt costs a bcrypt
 * check, passwords have at least 10 characters, and 200 tries per 15 minutes is under 20,000 a day.</li>
 * </ul>
 * The check doesn't depend on whether the email has an account, so a lock looks the same for
 * unknown and existing emails. In memory, so it resets on restart and is per instance, which is
 * fine for a single-instance deployment.
 * <p>
 * The enabled demo account is exempt: its password is printed on the login page, so a lock would
 * protect nothing and only let anyone block the demo.
 */
@Service
public class LoginAttemptService {

	static final int MAX_FAILURES = 5;

	static final int MAX_EMAIL_FAILURES = 200;

	static final Duration WINDOW = Duration.ofMinutes(15);

	static final Duration LOCK_DURATION = Duration.ofMinutes(15);

	/** Above this many tracked keys, stale entries are pruned so random emails can't grow the maps forever. */
	static final int PRUNE_THRESHOLD = 10_000;

	private final Clock clock;

	private final AppProperties properties;

	/** Keyed on (normalized email, client IP). */
	private final ConcurrentHashMap<String, Attempts> byEmailAndIp = new ConcurrentHashMap<>();

	/** Keyed on the normalized email alone (the backstop). */
	private final ConcurrentHashMap<String, Attempts> byEmail = new ConcurrentHashMap<>();

	LoginAttemptService(Clock clock, AppProperties properties) {
		this.clock = clock;
		this.properties = properties;
	}

	/** The client IP behind an authentication request, from its {@link WebAuthenticationDetails}. */
	static String clientIp(Object authenticationDetails) {
		return authenticationDetails instanceof WebAuthenticationDetails web ? web.getRemoteAddress() : null;
	}

	public boolean isLocked(String email, String ip) {
		if (isDemo(email)) {
			return false;
		}
		Instant now = clock.instant();
		return lockedAt(byEmailAndIp.get(pairKey(email, ip)), now) || lockedAt(byEmail.get(key(email)), now);
	}

	public void recordFailure(String email, String ip) {
		if (isDemo(email)) {
			return;
		}
		Instant now = clock.instant();
		record(byEmailAndIp, pairKey(email, ip), MAX_FAILURES, now);
		record(byEmail, key(email), MAX_EMAIL_FAILURES, now);
	}

	/** Clears this client's failures for the email; the email-wide backstop keeps counting. */
	public void recordSuccess(String email, String ip) {
		byEmailAndIp.remove(pairKey(email, ip));
	}

	private static void record(ConcurrentHashMap<String, Attempts> attempts, String key, int maxFailures,
			Instant now) {
		attempts.compute(key, (k, entry) -> {
			if (entry != null && entry.lockedAt(now)) {
				return entry; // Failures while locked neither count nor extend the lock.
			}
			List<Instant> recent = new ArrayList<>();
			if (entry != null) {
				entry.failures().stream().filter(t -> isRecent(t, now)).forEach(recent::add);
			}
			recent.add(now);
			if (recent.size() >= maxFailures) {
				return new Attempts(List.of(), now.plus(LOCK_DURATION));
			}
			return new Attempts(List.copyOf(recent), null);
		});
		if (attempts.size() > PRUNE_THRESHOLD) {
			attempts.values().removeIf(entry -> entry.isStale(now));
		}
	}

	private boolean isDemo(String email) {
		AppProperties.Demo demo = properties.demo();
		return demo != null && demo.enabled() && key(email).equals(key(demo.email()));
	}

	private static boolean lockedAt(Attempts entry, Instant now) {
		return entry != null && entry.lockedAt(now);
	}

	private static boolean isRecent(Instant failure, Instant now) {
		return failure.isAfter(now.minus(WINDOW));
	}

	private static String key(String email) {
		return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
	}

	/** A space can't appear in a trimmed email or an IP address, so it separates the two unambiguously. */
	private static String pairKey(String email, String ip) {
		return key(email) + " " + (ip == null ? "" : ip);
	}

	private record Attempts(List<Instant> failures, Instant lockedUntil) {

		boolean lockedAt(Instant now) {
			return lockedUntil != null && now.isBefore(lockedUntil);
		}

		boolean isStale(Instant now) {
			return !lockedAt(now) && failures.stream().noneMatch(t -> isRecent(t, now));
		}

	}

}

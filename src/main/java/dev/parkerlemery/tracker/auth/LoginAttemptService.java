package dev.parkerlemery.tracker.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import dev.parkerlemery.tracker.common.AppProperties;

/**
 * Brute-force protection: {@value #MAX_FAILURES} failed sign-ins for an email within
 * {@link #WINDOW} lock that email for {@link #LOCK_DURATION}. Shared by the form and the API
 * (both feed it through {@link AuthEventsListener}). In memory, so it resets on restart and is
 * per instance, which is fine for a single-instance deployment.
 * <p>
 * The enabled demo account is exempt: its password is printed on the login page, so a lock would
 * protect nothing and only let anyone block the demo.
 */
@Service
public class LoginAttemptService {

	static final int MAX_FAILURES = 5;

	static final Duration WINDOW = Duration.ofMinutes(15);

	static final Duration LOCK_DURATION = Duration.ofMinutes(15);

	/** Above this many tracked emails, stale entries are pruned so random emails can't grow the map forever. */
	static final int PRUNE_THRESHOLD = 10_000;

	private final Clock clock;

	private final AppProperties properties;

	private final ConcurrentHashMap<String, Attempts> attempts = new ConcurrentHashMap<>();

	LoginAttemptService(Clock clock, AppProperties properties) {
		this.clock = clock;
		this.properties = properties;
	}

	public boolean isLocked(String email) {
		if (isDemo(email)) {
			return false;
		}
		Attempts entry = attempts.get(key(email));
		return entry != null && entry.lockedAt(clock.instant());
	}

	public void recordFailure(String email) {
		if (isDemo(email)) {
			return;
		}
		Instant now = clock.instant();
		attempts.compute(key(email), (k, entry) -> {
			if (entry != null && entry.lockedAt(now)) {
				return entry; // Failures while locked neither count nor extend the lock.
			}
			List<Instant> recent = new ArrayList<>();
			if (entry != null) {
				entry.failures().stream().filter(t -> isRecent(t, now)).forEach(recent::add);
			}
			recent.add(now);
			if (recent.size() >= MAX_FAILURES) {
				return new Attempts(List.of(), now.plus(LOCK_DURATION));
			}
			return new Attempts(List.copyOf(recent), null);
		});
		if (attempts.size() > PRUNE_THRESHOLD) {
			attempts.values().removeIf(entry -> entry.isStale(now));
		}
	}

	public void recordSuccess(String email) {
		attempts.remove(key(email));
	}

	private boolean isDemo(String email) {
		AppProperties.Demo demo = properties.demo();
		return demo != null && demo.enabled() && key(email).equals(key(demo.email()));
	}

	private static boolean isRecent(Instant failure, Instant now) {
		return failure.isAfter(now.minus(WINDOW));
	}

	private static String key(String email) {
		return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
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

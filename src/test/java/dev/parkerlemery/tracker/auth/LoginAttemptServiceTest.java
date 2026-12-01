package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.support.MutableClock;

class LoginAttemptServiceTest {

	private static final String EMAIL = "someone@test.local";

	private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));

	private final LoginAttemptService service = new LoginAttemptService(clock, demo(false));

	private static AppProperties demo(boolean enabled) {
		return new AppProperties("America/New_York", null, null, null,
				new AppProperties.Demo(enabled, "Demo@Example.com", "demo-pass-2026"));
	}

	private void fail(int times) {
		for (int i = 0; i < times; i++) {
			service.recordFailure(EMAIL);
			clock.advance(Duration.ofSeconds(10));
		}
	}

	@Test
	void locksAfterFiveFailuresWithinFifteenMinutes() {
		fail(4);
		assertThat(service.isLocked(EMAIL)).isFalse();
		fail(1);
		assertThat(service.isLocked(EMAIL)).isTrue();
	}

	@Test
	void keysIgnoreCaseAndSurroundingSpaces() {
		for (int i = 0; i < 5; i++) {
			service.recordFailure(" SomeOne@Test.Local ");
		}
		assertThat(service.isLocked(EMAIL)).isTrue();
		assertThat(service.isLocked("SOMEONE@TEST.LOCAL")).isTrue();
	}

	@Test
	void unlocksAfterFifteenMinutes() {
		service.recordFailure(EMAIL);
		service.recordFailure(EMAIL);
		service.recordFailure(EMAIL);
		service.recordFailure(EMAIL);
		service.recordFailure(EMAIL);
		assertThat(service.isLocked(EMAIL)).isTrue();
		clock.advance(Duration.ofMinutes(15).minusSeconds(1));
		assertThat(service.isLocked(EMAIL)).isTrue();
		clock.advance(Duration.ofSeconds(2));
		assertThat(service.isLocked(EMAIL)).isFalse();
		// The lock wiped the old failures: one more failure does not re-lock.
		service.recordFailure(EMAIL);
		assertThat(service.isLocked(EMAIL)).isFalse();
	}

	@Test
	void oldFailuresOutsideWindowDoNotCount() {
		fail(3);
		clock.advance(Duration.ofMinutes(16));
		fail(2);
		assertThat(service.isLocked(EMAIL)).isFalse();
	}

	@Test
	void successClearsFailures() {
		fail(4);
		service.recordSuccess(EMAIL);
		fail(4);
		assertThat(service.isLocked(EMAIL)).isFalse();
	}

	@Test
	void otherEmailsAreUnaffected() {
		fail(5);
		assertThat(service.isLocked("other@test.local")).isFalse();
	}

	@Test
	void nullEmailIsNeverLocked() {
		service.recordFailure(null);
		assertThat(service.isLocked(null)).isFalse();
	}

	@Test
	void enabledDemoEmailIsNeverLockedButOthersStillAre() {
		LoginAttemptService withDemo = new LoginAttemptService(clock, demo(true));
		for (int i = 0; i < 10; i++) {
			withDemo.recordFailure(" DEMO@example.COM ");
			withDemo.recordFailure(EMAIL);
		}
		assertThat(withDemo.isLocked("demo@example.com")).isFalse();
		assertThat(withDemo.isLocked(EMAIL)).isTrue();
	}

	@Test
	void demoEmailIsLockedLikeAnyOtherWhenDemoDisabled() {
		for (int i = 0; i < 5; i++) {
			service.recordFailure("demo@example.com");
		}
		assertThat(service.isLocked("demo@example.com")).isTrue();
	}

}

package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.support.MutableClock;

class LoginAttemptServiceTest {

	private static final String EMAIL = "someone@test.local";

	private static final String IP_A = "203.0.113.10";

	private static final String IP_B = "198.51.100.20";

	private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));

	private final LoginAttemptService service = new LoginAttemptService(clock, demo(false));

	private static AppProperties demo(boolean enabled) {
		return new AppProperties("America/New_York", null, null, null,
				new AppProperties.Demo(enabled, "Demo@Example.com", "demo-pass-2026"));
	}

	private void fail(int times) {
		fail(times, IP_A);
	}

	private void fail(int times, String ip) {
		for (int i = 0; i < times; i++) {
			service.recordFailure(EMAIL, ip);
			clock.advance(Duration.ofSeconds(10));
		}
	}

	@Test
	void locksAfterFiveFailuresWithinFifteenMinutes() {
		fail(4);
		assertThat(service.isLocked(EMAIL, IP_A)).isFalse();
		fail(1);
		assertThat(service.isLocked(EMAIL, IP_A)).isTrue();
	}

	@Test
	void lockIsPerClientIpSoTheOwnerElsewhereCanStillSignIn() {
		fail(5, IP_A);
		assertThat(service.isLocked(EMAIL, IP_A)).isTrue();
		assertThat(service.isLocked(EMAIL, IP_B)).isFalse();
		assertThat(service.isLocked(EMAIL, null)).isFalse();
	}

	@Test
	void emailWideBackstopLocksEveryIpAfterFiftyFailuresFromManyIps() {
		// Four failures from each address never trips the per-IP lock...
		for (int i = 0; i < 12; i++) {
			fail(4, "10.0.0." + i);
		}
		fail(1, "10.0.1.1");
		assertThat(service.isLocked(EMAIL, IP_B)).as("49 failures").isFalse();
		fail(1, "10.0.1.2");
		// ...but the fiftieth across all of them locks the email from anywhere.
		assertThat(service.isLocked(EMAIL, IP_B)).as("50 failures").isTrue();
		assertThat(service.isLocked("other@test.local", IP_B)).isFalse();
		clock.advance(LoginAttemptService.LOCK_DURATION);
		assertThat(service.isLocked(EMAIL, IP_B)).isFalse();
	}

	@Test
	void backstopIgnoresFailuresOutsideTheWindow() {
		for (int i = 0; i < 10; i++) {
			fail(4, "10.0.0." + i);
		}
		clock.advance(Duration.ofMinutes(16));
		for (int i = 0; i < 4; i++) {
			fail(4, "10.0.2." + i);
		}
		assertThat(service.isLocked(EMAIL, IP_B)).isFalse();
	}

	@Test
	void keysIgnoreCaseAndSurroundingSpaces() {
		for (int i = 0; i < 5; i++) {
			service.recordFailure(" SomeOne@Test.Local ", IP_A);
		}
		assertThat(service.isLocked(EMAIL, IP_A)).isTrue();
		assertThat(service.isLocked("SOMEONE@TEST.LOCAL", IP_A)).isTrue();
	}

	@Test
	void unlocksAfterFifteenMinutes() {
		for (int i = 0; i < 5; i++) {
			service.recordFailure(EMAIL, IP_A);
		}
		assertThat(service.isLocked(EMAIL, IP_A)).isTrue();
		clock.advance(Duration.ofMinutes(15).minusSeconds(1));
		assertThat(service.isLocked(EMAIL, IP_A)).isTrue();
		clock.advance(Duration.ofSeconds(2));
		assertThat(service.isLocked(EMAIL, IP_A)).isFalse();
		// The lock wiped the old failures: one more failure does not re-lock.
		service.recordFailure(EMAIL, IP_A);
		assertThat(service.isLocked(EMAIL, IP_A)).isFalse();
	}

	@Test
	void oldFailuresOutsideWindowDoNotCount() {
		fail(3);
		clock.advance(Duration.ofMinutes(16));
		fail(2);
		assertThat(service.isLocked(EMAIL, IP_A)).isFalse();
	}

	@Test
	void successClearsThatClientsFailures() {
		fail(4);
		service.recordSuccess(EMAIL, IP_A);
		fail(4);
		assertThat(service.isLocked(EMAIL, IP_A)).isFalse();
	}

	@Test
	void successDoesNotResetTheEmailWideBackstop() {
		for (int i = 0; i < 12; i++) {
			fail(4, "10.0.0." + i);
		}
		service.recordSuccess(EMAIL, IP_B);
		fail(2, "10.0.1.1");
		assertThat(service.isLocked(EMAIL, IP_B)).isTrue();
	}

	@Test
	void otherEmailsAreUnaffected() {
		fail(5);
		assertThat(service.isLocked("other@test.local", IP_A)).isFalse();
	}

	@Test
	void nullEmailAndIpAreHandled() {
		service.recordFailure(null, null);
		assertThat(service.isLocked(null, null)).isFalse();
	}

	@Test
	void enabledDemoEmailIsNeverLockedButOthersStillAre() {
		LoginAttemptService withDemo = new LoginAttemptService(clock, demo(true));
		for (int i = 0; i < 60; i++) {
			withDemo.recordFailure(" DEMO@example.COM ", IP_A);
			withDemo.recordFailure(EMAIL, IP_A);
		}
		assertThat(withDemo.isLocked("demo@example.com", IP_A)).isFalse();
		assertThat(withDemo.isLocked("demo@example.com", IP_B)).isFalse();
		assertThat(withDemo.isLocked(EMAIL, IP_A)).isTrue();
	}

	@Test
	void demoEmailIsLockedLikeAnyOtherWhenDemoDisabled() {
		for (int i = 0; i < 5; i++) {
			service.recordFailure("demo@example.com", IP_A);
		}
		assertThat(service.isLocked("demo@example.com", IP_A)).isTrue();
	}

}

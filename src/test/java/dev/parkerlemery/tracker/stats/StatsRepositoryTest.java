package dev.parkerlemery.tracker.stats;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.GHOSTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OFFER;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

/**
 * The fixture lies in the past relative to the real (system UTC) test clock, so every date passes
 * the services' "not in the future" validation unchanged.
 */
@IntegrationTest
class StatsRepositoryTest {

	static final ZoneId NY = ZoneId.of("America/New_York");

	/** Monday, 10:00 in New York. */
	static final Instant T0 = Instant.parse("2026-09-07T14:00:00Z");

	static final LocalDate WEEK_1 = LocalDate.of(2026, 9, 7);

	static final LocalDate WEEK_3 = LocalDate.of(2026, 9, 21);

	static final FunnelStats FIXTURE_FUNNEL = new FunnelStats(5, 1, 1, 1, Map.of(SAVED, 1L, APPLIED, 2L, OA, 0L,
			INTERVIEW, 0L, OFFER, 1L, REJECTED, 1L, GHOSTED, 1L, WITHDRAWN, 0L));

	@Autowired
	StatsRepository repo;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService status;

	@Autowired
	ResumeService resumes;

	@Autowired
	TestUsers testUsers;

	static Instant d(int n) {
		return T0.plus(Duration.ofDays(n));
	}

	private long create(TestUser u, Long resumeId, ApplicationStatus initial, Instant at) {
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", null, null, null, resumeId, null, null,
				null, null, null, null, initial, at);
		return applications.create(u.id(), cmd).id();
	}

	private void change(TestUser u, long app, ApplicationStatus to, Instant at) {
		status.changeStatus(u.id(), app, to, at, null);
	}

	/** The brief's fixture (apps A-F) for a new New York user. */
	private TestUser fixture() {
		TestUser u = testUsers.create("America/New_York");
		long r1 = resumes.create(u.id(), new ResumeRequest("R1", null)).id();
		long r2 = resumes.create(u.id(), new ResumeRequest("R2", null)).id();

		long a = create(u, r1, APPLIED, T0);
		change(u, a, OA, d(3));
		change(u, a, INTERVIEW, d(10));
		change(u, a, OFFER, d(20));

		long b = create(u, r1, APPLIED, d(1));
		change(u, b, REJECTED, d(6));

		long c = create(u, r2, APPLIED, d(2));
		status.applyAutomated(u.id(), c, GHOSTED, ChangedBy.SCHEDULER, d(34), null);

		create(u, r2, APPLIED, d(2)); // D

		create(u, null, SAVED, T0); // E

		long f = create(u, null, APPLIED, T0);
		change(u, f, OA, d(2));
		status.undoLastChange(u.id(), f);
		return u;
	}

	private void assertFixtureStats(TestUser u, long r1Id) {
		assertThat(repo.funnel(u.id())).isEqualTo(FIXTURE_FUNNEL);
		assertThat(repo.resumePerformance(u.id())).extracting(ResumePerformance::resumeId).first().isEqualTo(r1Id);
		assertThat(repo.resumePerformance(u.id())).extracting(ResumePerformance::label, ResumePerformance::applied)
			.containsExactly(tuple("R1", 2L), tuple("R2", 2L),
					tuple("No resume", 1L));
		assertThat(repo.responseTime(u.id())).isEqualTo(new ResponseTimeStats(2, 2, 4.0, 4.0));
		assertThat(repo.weekly(u.id(), NY, WEEK_1, WEEK_3)).containsExactly(
				new WeeklyActivity(WEEK_1, 5, 2), new WeeklyActivity(WEEK_1.plusWeeks(1), 0, 0),
				new WeeklyActivity(WEEK_3, 0, 0));
	}

	private long resumeId(TestUser u, String label) {
		return resumes.list(u.id()).stream().filter(r -> r.label().equals(label)).findFirst().orElseThrow().id();
	}

	@Test
	void funnel() {
		TestUser u = fixture();
		assertThat(repo.funnel(u.id())).isEqualTo(FIXTURE_FUNNEL);
	}

	@Test
	void resumePerformance() {
		TestUser u = fixture();
		assertThat(repo.resumePerformance(u.id())).containsExactly(
				new ResumePerformance(resumeId(u, "R1"), "R1", 2, 1, 0.5),
				new ResumePerformance(resumeId(u, "R2"), "R2", 2, 0, 0.0),
				new ResumePerformance(null, "No resume", 1, 0, 0.0));
	}

	@Test
	void responseTime() {
		// A: 3.0 days, B: 5.0 days; C's ghosting is by the scheduler and F's OA was undone.
		// Awaiting: D and F (current status APPLIED).
		TestUser u = fixture();
		assertThat(repo.responseTime(u.id())).isEqualTo(new ResponseTimeStats(2, 2, 4.0, 4.0));
	}

	@Test
	void responseTimeRoundsToOneDecimalAndMedianIsPercentileCont() {
		TestUser u = testUsers.create("America/New_York");
		long a = create(u, null, APPLIED, T0);
		change(u, a, OA, T0.plus(Duration.ofHours(25))); // 1.0417 days
		long b = create(u, null, APPLIED, T0);
		change(u, b, REJECTED, T0.plus(Duration.ofHours(60))); // 2.5 days
		long c = create(u, null, APPLIED, T0);
		change(u, c, INTERVIEW, T0.plus(Duration.ofHours(100))); // 4.1667 days
		long e = create(u, null, APPLIED, T0);
		change(u, e, OFFER, T0.plus(Duration.ofHours(200))); // 8.3333 days

		// average 4.0104 -> 4.0; median (2.5 + 4.1667) / 2 = 3.3333 -> 3.3
		assertThat(repo.responseTime(u.id())).isEqualTo(new ResponseTimeStats(4, 0, 4.0, 3.3));
	}

	@Test
	void weekly() {
		TestUser u = fixture();
		assertThat(repo.weekly(u.id(), NY, WEEK_1, WEEK_3)).containsExactly(new WeeklyActivity(WEEK_1, 5, 2),
				new WeeklyActivity(LocalDate.of(2026, 9, 14), 0, 0), new WeeklyActivity(WEEK_3, 0, 0));
	}

	@Test
	void weeklyBucketsByUserTimezoneNotUtc() {
		TestUser u = testUsers.create("America/New_York");
		create(u, null, APPLIED, Instant.parse("2026-09-14T03:30:00Z")); // Sun 13 Sep, 23:30 in New York

		assertThat(repo.weekly(u.id(), NY, WEEK_1, LocalDate.of(2026, 9, 14)))
			.containsExactly(new WeeklyActivity(WEEK_1, 1, 0), new WeeklyActivity(LocalDate.of(2026, 9, 14), 0, 0));
	}

	@Test
	void emptyUserHasZerosAndNullAverages() {
		TestUser u = testUsers.create("America/New_York");

		assertThat(repo.funnel(u.id())).isEqualTo(new FunnelStats(0, 0, 0, 0, Map.of(SAVED, 0L, APPLIED, 0L, OA, 0L,
				INTERVIEW, 0L, OFFER, 0L, REJECTED, 0L, GHOSTED, 0L, WITHDRAWN, 0L)));
		assertThat(repo.resumePerformance(u.id())).isEmpty();
		assertThat(repo.responseTime(u.id())).isEqualTo(new ResponseTimeStats(0, 0, null, null));
		assertThat(repo.weekly(u.id(), NY, WEEK_1, WEEK_1.plusWeeks(1)))
			.containsExactly(new WeeklyActivity(WEEK_1, 0, 0), new WeeklyActivity(WEEK_1.plusWeeks(1), 0, 0));
	}

	@Test
	void otherUsersDataNeverCounted() {
		TestUser u = fixture();
		long r1 = resumeId(u, "R1");
		assertFixtureStats(u, r1);

		TestUser other = fixture();
		long extra = create(other, resumeId(other, "R1"), APPLIED, d(1));
		change(other, extra, OA, d(4));

		assertFixtureStats(u, r1);
		assertThat(repo.resumePerformance(u.id())).extracting(ResumePerformance::resumeId)
			.doesNotContain(resumeId(other, "R1"), resumeId(other, "R2"));
		assertThat(repo.funnel(other.id()).applied()).isEqualTo(6);
	}

	@Test
	void resumeOrderIsAppliedDescThenLabel() {
		TestUser u = testUsers.create("America/New_York");
		long zeta = resumes.create(u.id(), new ResumeRequest("Zeta", null)).id();
		long alpha = resumes.create(u.id(), new ResumeRequest("Alpha", null)).id();
		long beta = resumes.create(u.id(), new ResumeRequest("Beta", null)).id();
		create(u, zeta, APPLIED, T0);
		create(u, zeta, APPLIED, T0);
		create(u, beta, APPLIED, T0);
		create(u, alpha, APPLIED, T0);
		create(u, alpha, SAVED, T0); // never applied: not counted

		assertThat(repo.resumePerformance(u.id())).extracting(ResumePerformance::label, ResumePerformance::applied)
			.containsExactly(tuple("Zeta", 2L),
					tuple("Alpha", 1L), tuple("Beta", 1L));
	}

}

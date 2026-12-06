package dev.parkerlemery.tracker.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.companies.ContactRequest;
import dev.parkerlemery.tracker.companies.ContactService;
import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.resumes.ResumeView;
import dev.parkerlemery.tracker.stats.StatsService;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
@DemoEnabled
class DemoDataServiceTest {

	/** {@code app.jobs.token} in application.yml when APP_JOBS_TOKEN is unset. */
	static final String JOB_TOKEN = "dev-jobs-token";

	@Autowired
	DemoDataService demoData;

	@Autowired
	DemoAccountInitializer initializer;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	@Autowired
	StatsService stats;

	@Autowired
	TestUsers testUsers;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	ResumeService resumes;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	InterviewService interviews;

	@Autowired
	ContactService contacts;

	@Autowired
	PasswordEncoder passwordEncoder;

	private long demoUserId() {
		return jdbc.sql("SELECT id FROM users WHERE lower(email) = ?").param(DemoEnabled.EMAIL)
			.query(Long.class)
			.single();
	}

	private Map<String, Long> statusCounts(long userId) {
		Map<String, Long> counts = new TreeMap<>();
		jdbc.sql("SELECT status, count(*) AS n FROM applications WHERE user_id = ? GROUP BY status")
			.param(userId)
			.query((rs, row) -> counts.put(rs.getString("status"), rs.getLong("n")))
			.list();
		return counts;
	}

	/** Row counts in every table the reset touches, for one user. */
	private Map<String, Object> rowCounts(long userId) {
		return jdbc.sql("""
				SELECT (SELECT count(*) FROM applications WHERE user_id = :u) AS applications,
				       (SELECT count(*) FROM companies WHERE user_id = :u) AS companies,
				       (SELECT count(*) FROM resumes WHERE user_id = :u) AS resumes,
				       (SELECT count(*) FROM contacts c JOIN companies co ON co.id = c.company_id
				         WHERE co.user_id = :u) AS contacts,
				       (SELECT count(*) FROM interviews i JOIN applications a ON a.id = i.application_id
				         WHERE a.user_id = :u) AS interviews,
				       (SELECT count(*) FROM status_history h JOIN applications a ON a.id = h.application_id
				         WHERE a.user_id = :u) AS status_history
				""").param("u", userId).query().singleRow();
	}

	private long historyCount(long userId, String condition) {
		return jdbc.sql("""
				SELECT count(*) FROM status_history h JOIN applications a ON a.id = h.application_id
				 WHERE a.user_id = ? AND\s""" + condition).param(userId).query(Long.class).single();
	}

	@Test
	void resetIsIdempotent() {
		assertThat(demoData.reset()).isEqualTo(24);
		long userId = demoUserId();
		Map<String, Long> firstStatuses = statusCounts(userId);
		Map<String, Object> firstRows = rowCounts(userId);

		assertThat(demoData.reset()).isEqualTo(24);

		assertThat(demoUserId()).isEqualTo(userId);
		assertThat(statusCounts(userId)).isEqualTo(firstStatuses);
		assertThat(rowCounts(userId)).isEqualTo(firstRows)
			.containsEntry("applications", 24L)
			.containsEntry("companies", 8L)
			.containsEntry("resumes", 2L)
			.containsEntry("interviews", 3L)
			.containsEntry("contacts", 2L);
		assertThat(jdbc.sql("SELECT label FROM resumes WHERE user_id = ? ORDER BY label").param(userId)
			.query(String.class)
			.list()).containsExactly("Backend v1", "Backend v2");
	}

	@Test
	void seedCoversEveryStatusAndAutomationMarkers() {
		demoData.reset();
		long userId = demoUserId();

		Map<String, Long> counts = statusCounts(userId);
		for (ApplicationStatus status : ApplicationStatus.values()) {
			assertThat(counts.getOrDefault(status.name(), 0L)).as(status.name()).isPositive();
		}
		assertThat(historyCount(userId, "h.changed_by = 'SCHEDULER' AND h.new_status = 'GHOSTED'")).isPositive();
		assertThat(historyCount(userId, "h.is_undo")).isPositive();
		assertThat(historyCount(userId, "h.reverted_by_id IS NOT NULL")).isPositive();
		assertThat(historyCount(userId, "h.is_correction")).isPositive();
	}

	@Test
	void seedTimesAreInThePastLastTenWeeksExceptOneUpcomingInterview() {
		demoData.reset();
		long userId = demoUserId();
		Instant now = clock.instant();

		assertThat(jdbc.sql("""
				SELECT count(*) FROM status_history h JOIN applications a ON a.id = h.application_id
				 WHERE a.user_id = ? AND h.occurred_at > ?""").param(userId).param(Timestamp.from(now))
			.query(Long.class)
			.single()).isZero();
		Instant oldest = jdbc.sql("""
				SELECT min(h.occurred_at) FROM status_history h JOIN applications a ON a.id = h.application_id
				 WHERE a.user_id = ?""").param(userId).query(Timestamp.class).single().toInstant();
		assertThat(oldest).isAfter(now.minus(Duration.ofDays(70)));
		assertThat(jdbc.sql("""
				SELECT count(*) FROM interviews i JOIN applications a ON a.id = i.application_id
				 WHERE a.user_id = ? AND i.scheduled_at > ?""").param(userId).param(Timestamp.from(now))
			.query(Long.class)
			.single()).isPositive();
		assertThat(jdbc.sql("SELECT timezone FROM users WHERE id = ?").param(userId).query(String.class).single())
			.isEqualTo("America/New_York");
		assertThat(jdbc.sql("SELECT count(*) FROM applications WHERE user_id = ? AND notes LIKE '%<%'")
			.param(userId)
			.query(Long.class)
			.single()).isZero();
	}

	@Test
	void demoStatsAreNonTrivial() {
		demoData.reset();
		long userId = demoUserId();

		assertThat(stats.funnel(userId).applied()).isGreaterThanOrEqualTo(15);
		assertThat(stats.funnel(userId).offer()).isPositive();
		assertThat(stats.responseTime(userId).responded()).isGreaterThanOrEqualTo(3);
	}

	@Test
	void resetDoesNotTouchOtherUsers() {
		demoData.reset();
		TestUser other = testUsers.create();
		// Same resume label and company name as the seed: per-user unique indexes must not collide.
		ResumeView resume = resumes.create(other.id(), new ResumeRequest("Backend v1", null));
		ApplicationDetails app = applications.create(other.id(),
				new CreateApplicationCommand("Northwind Labs", "Staff Engineer", null, null, null, resume.id(), null,
						null, null, null, "Mine, not the demo's", null, ApplicationStatus.APPLIED,
						clock.instant().minus(Duration.ofDays(3))));
		statuses.changeStatus(other.id(), app.id(), ApplicationStatus.INTERVIEW, null, null);
		interviews.create(other.id(), app.id(),
				new InterviewRequest(clock.instant().plus(Duration.ofDays(2)), InterviewType.TECHNICAL, null));
		contacts.create(other.id(), app.companyId(), new ContactRequest("Pat Example", null, null, null));
		Map<String, Object> before = rowCounts(other.id());
		assertThat(before).containsEntry("applications", 1L)
			.containsEntry("companies", 1L)
			.containsEntry("resumes", 1L)
			.containsEntry("contacts", 1L)
			.containsEntry("interviews", 1L)
			.containsEntry("status_history", 2L);

		demoData.reset();

		assertThat(rowCounts(other.id())).isEqualTo(before);
		assertThat(applications.get(other.id(), app.id()).status()).isEqualTo(ApplicationStatus.INTERVIEW);
	}

	@Test
	void demoUserIsFlagged() {
		demoData.reset();
		assertThat(jdbc.sql("SELECT is_demo FROM users WHERE lower(email) = ?").param(DemoEnabled.EMAIL)
			.query(Boolean.class)
			.single()).isTrue();
	}

	@Test
	void initializerLeavesAnExistingDemoUserAlone() throws Exception {
		demoData.reset();
		long userId = demoUserId();
		var idsBefore = jdbc.sql("SELECT id FROM applications WHERE user_id = ? ORDER BY id").param(userId)
			.query(Long.class)
			.list();

		initializer.run(null);

		assertThat(jdbc.sql("SELECT id FROM applications WHERE user_id = ? ORDER BY id").param(userId)
			.query(Long.class)
			.list()).isEqualTo(idsBefore);
	}

	@Test
	void demoResetJobRunsThroughEndpoint() {
		demoData.reset();
		long userId = demoUserId();
		// A visitor's edit is wiped by the next reset.
		jdbc.sql("DELETE FROM applications WHERE user_id = ? AND status = 'OFFER'").param(userId).update();

		MvcTestResult result = mvc.post().uri("/internal/jobs/demo-reset").header("X-Job-Token", JOB_TOKEN).exchange();

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("SUCCEEDED");
		assertThat(result).bodyJson().extractingPath("$.itemsProcessed").isEqualTo(24);
		assertThat(statusCounts(userId)).containsEntry("OFFER", 1L);
	}

	private MvcTestResult formLogin(String email, String password) {
		return mvc.post().uri("/login").param("email", email).param("password", password).with(csrf()).exchange();
	}

	@Test
	void demoCredentialsLogIn() {
		demoData.reset();
		MvcTestResult login = formLogin(DemoEnabled.EMAIL, DemoEnabled.PASSWORD);
		assertThat(login).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");
	}

	@Test
	void everyStatusIsSeededExactlyAsPlanned() {
		demoData.reset();
		Map<String, Long> expected = new TreeMap<>();
		Arrays.stream(new Object[][] { { "SAVED", 3L }, { "APPLIED", 6L }, { "OA", 3L }, { "INTERVIEW", 3L },
				{ "OFFER", 1L }, { "REJECTED", 4L }, { "GHOSTED", 2L }, { "WITHDRAWN", 2L } })
			.forEach(pair -> expected.put((String) pair[0], (Long) pair[1]));
		assertThat(statusCounts(demoUserId())).isEqualTo(expected);
	}

	@Test
	void demoAccountIsNotLockedOutByWrongPasswords() {
		demoData.reset();
		for (int i = 0; i < 6; i++) {
			assertThat(formLogin(DemoEnabled.EMAIL.toUpperCase(), "wrong-password")).hasRedirectedUrl("/login?error");
		}
		assertThat(formLogin(DemoEnabled.EMAIL, DemoEnabled.PASSWORD)).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
	}

	@Test
	void realUsersAreStillLockedAfterFiveFailuresWhileDemoIsOn() {
		TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			assertThat(formLogin(user.email(), "wrong-password")).hasRedirectedUrl("/login?error");
		}
		MvcTestResult locked = formLogin(user.email(), user.password());
		assertThat(locked).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?error");
		assertThat(mvc.get().uri("/login?error").session((MockHttpSession) locked.getRequest().getSession(false)))
			.bodyText()
			.contains("Too many attempts. Try again in 15 minutes.");
	}

	@Test
	void resetRefusesToWipeANonDemoAccount() {
		TestUser real = testUsers.create();
		resumes.create(real.id(), new ResumeRequest("Backend v1", null));
		Map<String, Object> before = rowCounts(real.id());

		assertThatThrownBy(() -> demoData.reset(real.email(), DemoEnabled.PASSWORD)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("is not a demo account");

		assertThat(rowCounts(real.id())).isEqualTo(before).containsEntry("resumes", 1L);
		assertThat(jdbc.sql("SELECT is_demo FROM users WHERE id = ?").param(real.id()).query(Boolean.class).single())
			.isFalse();
	}

	@Test
	void resetWithARotatedPasswordSignsInWithTheNewOneOnly() {
		String email = "demo-rotate-" + UUID.randomUUID() + "@test.local";
		demoData.reset(email, "first-demo-password-A");
		assertThat(formLogin(email, "first-demo-password-A")).hasRedirectedUrl("/dashboard");

		demoData.reset(email, "second-demo-password-B");

		assertThat(formLogin(email, "second-demo-password-B")).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
		assertThat(formLogin(email, "first-demo-password-A")).hasRedirectedUrl("/login?error");
	}

	@Test
	void syncPasswordUpdatesOnlyWhenItDiffers() {
		String email = "demo-sync-" + UUID.randomUUID() + "@test.local";
		demoData.reset(email, "first-demo-password-A");
		assertThat(demoData.syncPassword(email, "first-demo-password-A")).isFalse();

		assertThat(demoData.syncPassword(email, "second-demo-password-B")).isTrue();

		assertThat(formLogin(email, "second-demo-password-B")).hasRedirectedUrl("/dashboard");
		assertThat(formLogin(email, "first-demo-password-A")).hasRedirectedUrl("/login?error");
	}

	@Test
	void initializerSyncsAnExistingDemoUsersPasswordWithoutReseeding() throws Exception {
		demoData.reset();
		long userId = demoUserId();
		var idsBefore = jdbc.sql("SELECT id FROM applications WHERE user_id = ? ORDER BY id").param(userId)
			.query(Long.class)
			.list();
		// As if the account was seeded under an older APP_DEMO_PASSWORD.
		jdbc.sql("UPDATE users SET password_hash = ? WHERE id = ?")
			.param(passwordEncoder.encode("an-older-demo-password"))
			.param(userId)
			.update();
		assertThat(formLogin(DemoEnabled.EMAIL, DemoEnabled.PASSWORD)).hasRedirectedUrl("/login?error");

		initializer.run(null);

		assertThat(formLogin(DemoEnabled.EMAIL, DemoEnabled.PASSWORD)).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
		assertThat(jdbc.sql("SELECT id FROM applications WHERE user_id = ? ORDER BY id").param(userId)
			.query(Long.class)
			.list()).isEqualTo(idsBefore);
	}

	@Test
	void syncPasswordRefusesANonDemoAccount() {
		TestUser real = testUsers.create();
		assertThatThrownBy(() -> demoData.syncPassword(real.email(), "some-other-password"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("is not a demo account");
		assertThat(formLogin(real.email(), real.password())).hasRedirectedUrl("/dashboard");
	}

}

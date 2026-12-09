package dev.parkerlemery.tracker.applications;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static dev.parkerlemery.tracker.applications.ChangedBy.MANUAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class JobApplicationServiceTest {

	@Autowired
	JobApplicationService service;

	@Autowired
	StatusHistoryRepository historyRepository;

	@Autowired
	ResumeService resumes;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	@Autowired
	CompanyService companies;

	@Autowired
	TransactionTemplate tx;

	private static CreateApplicationCommand cmd(String company, String title) {
		return new CreateApplicationCommand(company, title, null, null, null, null, null, null, null, null, null,
				null, null, null);
	}

	private static CreateApplicationCommand cmdWithUrl(String company, String title, String jobUrl) {
		return new CreateApplicationCommand(company, title, jobUrl, null, null, null, null, null, null, null, null,
				null, null, null);
	}

	private List<StatusHistoryEntry> history(long applicationId) {
		return historyRepository.findByApplicationIdOrderByIdAsc(applicationId);
	}

	private long applicationCount(long userId) {
		return jdbc.sql("SELECT count(*) FROM applications WHERE user_id = ?").param(userId)
			.query(Long.class)
			.single();
	}

	@Test
	void createDefaultsToSavedAndWritesCreationHistoryRow() {
		TestUser u = testUsers.create();
		var d = service.create(u.id(), cmd("Stripe", "Backend Engineer"));
		assertThat(d.status()).isEqualTo(SAVED);
		assertThat(d.companyName()).isEqualTo("Stripe");
		assertThat(d.appliedAt()).isNull();
		assertThat(d.lastStatusChangeAt()).isNotNull();
		assertThat(history(d.id())).singleElement().satisfies(h -> {
			assertThat(h.getOldStatus()).isNull();
			assertThat(h.getNewStatus()).isEqualTo(SAVED);
			assertThat(h.getChangedBy()).isEqualTo(MANUAL);
			assertThat(h.getOccurredAt()).isEqualTo(d.lastStatusChangeAt());
			assertThat(h.isCorrection()).isFalse();
			assertThat(h.isUndo()).isFalse();
			assertThat(h.getRevertedById()).isNull();
		});
		assertThat(service.get(u.id(), d.id())).isEqualTo(d);
	}

	@Test
	void createFromEmailRecordsEmailSource() {
		TestUser u = testUsers.create();
		Instant sent = Instant.parse("2026-11-20T09:15:00Z");
		long emailId = jdbc.sql("""
				INSERT INTO inbound_emails (user_id, message_id, from_address, received_at, fetched_at)
				VALUES (?, '<confirm@mail>', 'jobs-noreply@linkedin.com', ?, ?) RETURNING id""")
			.params(u.id(), Timestamp.from(sent), Timestamp.from(sent))
			.query(Long.class)
			.single();

		var d = service.createFromEmail(u.id(), cmd("Fernway", "Java Developer").withInitial(APPLIED, sent), emailId);

		assertThat(d.status()).isEqualTo(APPLIED);
		assertThat(d.appliedAt()).isEqualTo(sent);
		assertThat(history(d.id())).singleElement().satisfies(h -> {
			assertThat(h.getOldStatus()).isNull();
			assertThat(h.getNewStatus()).isEqualTo(APPLIED);
			assertThat(h.getOccurredAt()).isEqualTo(sent);
			assertThat(h.getChangedBy()).isEqualTo(ChangedBy.EMAIL);
			assertThat(h.getInboundEmailId()).isEqualTo(emailId);
		});
		assertThat(history(service.create(u.id(), cmd("Fernway", "Data Engineer")).id())).singleElement()
			.satisfies(h -> {
				assertThat(h.getChangedBy()).isEqualTo(MANUAL);
				assertThat(h.getInboundEmailId()).isNull();
			});
	}

	@Test
	void createAsAppliedInThePastSetsAppliedAt() {
		TestUser u = testUsers.create();
		Instant past = Instant.parse("2026-10-01T16:00:00Z");
		var d = service.create(u.id(), cmd("Stripe", "Backend Engineer").withInitial(APPLIED, past));
		assertThat(d.status()).isEqualTo(APPLIED);
		assertThat(d.appliedAt()).isEqualTo(past);
		assertThat(d.lastStatusChangeAt()).isEqualTo(past);
		assertThat(history(d.id())).singleElement().satisfies(h -> {
			assertThat(h.getNewStatus()).isEqualTo(APPLIED);
			assertThat(h.getOccurredAt()).isEqualTo(past);
		});
	}

	@Test
	void createInTheFutureIsRejected() {
		TestUser u = testUsers.create();
		Instant future = clock.instant().plus(Duration.ofMinutes(2));
		assertThatThrownBy(() -> service.create(u.id(), cmd("Stripe", "Backend").withInitial(APPLIED, future)))
			.isInstanceOf(BadRequestException.class);
		assertThat(applicationCount(u.id())).isZero();

		// "Now" (and a little clock skew) is not the future.
		var d = service.create(u.id(), cmd("Stripe", "Backend").withInitial(APPLIED, clock.instant()));
		assertThat(d.status()).isEqualTo(APPLIED);
	}

	@Test
	void reusesCompanyIgnoringCase() {
		TestUser u = testUsers.create();
		var a = service.create(u.id(), cmd("Stripe", "Backend Engineer"));
		var b = service.create(u.id(), cmd(" stripe ", "Frontend Engineer"));
		assertThat(b.companyId()).isEqualTo(a.companyId());
		assertThat(b.companyName()).isEqualTo("Stripe");
	}

	@Test
	void duplicateJobUrlIsConflict() {
		TestUser u = testUsers.create();
		var first = service.create(u.id(), cmdWithUrl("Stripe", "Backend", "https://stripe.com/jobs/1"));
		assertThatThrownBy(() -> service.create(u.id(), cmdWithUrl("Stripe", "Backend", " https://stripe.com/jobs/1 ")))
			.isInstanceOf(ConflictException.class)
			.hasMessage("You already have an application for this job URL");
		assertThat(applicationCount(u.id())).isEqualTo(1);

		// Updating another application to the same URL is also a conflict; keeping its own URL is not.
		var second = service.create(u.id(), cmdWithUrl("Stripe", "Frontend", "https://stripe.com/jobs/2"));
		assertThatThrownBy(() -> service.update(u.id(), second.id(),
				new UpdateApplicationCommand("Stripe", "Frontend", "https://stripe.com/jobs/1", null, null, null,
						null, null, null, null, null, null)))
			.isInstanceOf(ConflictException.class);
		var kept = service.update(u.id(), first.id(), new UpdateApplicationCommand("Stripe", "Backend II",
				"https://stripe.com/jobs/1", null, null, null, null, null, null, null, null, null));
		assertThat(kept.title()).isEqualTo("Backend II");

		// Another user may track the same URL.
		TestUser other = testUsers.create();
		service.create(other.id(), cmdWithUrl("Stripe", "Backend", "https://stripe.com/jobs/1"));
	}

	/**
	 * Lost race past the pre-check: another transaction holds an uncommitted row with the same URL,
	 * so the pre-check sees nothing and the insert blocks on the unique index. Once the other
	 * transaction commits, the insert fails and must surface as the same 409, not a 500.
	 */
	@Test
	void concurrentDuplicateJobUrlIsConflict() throws Exception {
		TestUser u = testUsers.create();
		long companyId = companies.findOrCreate(u.id(), "Stripe").getId();
		String url = "https://stripe.com/jobs/race";
		CountDownLatch inserted = new CountDownLatch(1);
		CompletableFuture<Void> other = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
			jdbc.sql("""
					INSERT INTO applications (user_id, company_id, title, job_url, status, last_status_change_at)
					VALUES (?, ?, 'Backend', ?, 'SAVED', ?)
					""").params(u.id(), companyId, url, Timestamp.from(clock.instant())).update();
			inserted.countDown();
			// Commit only once the service's insert is waiting on our row lock.
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (System.nanoTime() < deadline && jdbc.sql("""
					SELECT count(*) FROM pg_stat_activity
					 WHERE datname = current_database() AND wait_event_type = 'Lock'
					""").query(Long.class).single() == 0) {
				Thread.onSpinWait();
			}
		}));
		assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();

		assertThatThrownBy(() -> service.create(u.id(), cmdWithUrl("Stripe", "Backend", url)))
			.isInstanceOf(ConflictException.class)
			.hasMessage("You already have an application for this job URL");
		other.get(10, TimeUnit.SECONDS);
		assertThat(applicationCount(u.id())).isEqualTo(1);
		long histories = jdbc.sql("""
				SELECT count(*) FROM status_history h JOIN applications a ON a.id = h.application_id
				 WHERE a.user_id = ?
				""").param(u.id()).query(Long.class).single();
		assertThat(histories).isZero();
	}

	@Test
	void twoApplicationsWithBlankJobUrlAreAllowed() {
		TestUser u = testUsers.create();
		var a = service.create(u.id(), new CreateApplicationCommand("Stripe", "Backend", "", " ", null, null, null,
				null, "", null, "  ", "", null, null));
		var b = service.create(u.id(), cmdWithUrl("Stripe", "Frontend", "   "));
		assertThat(a.jobUrl()).isNull();
		assertThat(a.location()).isNull();
		assertThat(a.salaryCurrency()).isNull();
		assertThat(a.notes()).isNull();
		assertThat(a.descriptionSnapshot()).isNull();
		assertThat(b.jobUrl()).isNull();
		long nullUrls = jdbc.sql("SELECT count(*) FROM applications WHERE user_id = ? AND job_url IS NULL")
			.param(u.id())
			.query(Long.class)
			.single();
		assertThat(nullUrls).isEqualTo(2);
	}

	@Test
	void otherUsersResumeIdIsNotFoundAndNothingIsSaved() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long theirResume = resumes.create(other.id(), new ResumeRequest("Theirs", null)).id();
		var withTheirResume = new CreateApplicationCommand("Brand New Co", "Backend", null, null, null, theirResume,
				null, null, null, null, null, null, null, null);
		assertThatThrownBy(() -> service.create(u.id(), withTheirResume)).isInstanceOf(NotFoundException.class);
		assertThat(applicationCount(u.id())).isZero();
		// The whole transaction rolled back, including the company findOrCreate inserted.
		long companies = jdbc.sql("SELECT count(*) FROM companies WHERE user_id = ?").param(u.id())
			.query(Long.class)
			.single();
		assertThat(companies).isZero();

		// Own resume works, and the same rule applies on update.
		long mine = resumes.create(u.id(), new ResumeRequest("Mine", null)).id();
		var d = service.create(u.id(), new CreateApplicationCommand("Stripe", "Backend", null, null, null, mine, null,
				null, null, null, null, null, null, null));
		assertThat(d.resumeId()).isEqualTo(mine);
		assertThat(d.resumeLabel()).isEqualTo("Mine");
		assertThatThrownBy(() -> service.update(u.id(), d.id(), new UpdateApplicationCommand("Stripe", "Backend",
				null, null, null, theirResume, null, null, null, null, null, null)))
			.isInstanceOf(NotFoundException.class);
		assertThat(service.get(u.id(), d.id()).resumeId()).isEqualTo(mine);
	}

	@Test
	void salaryMinAboveMaxIsRejectedAndCurrencyIsUppercased() {
		TestUser u = testUsers.create();
		assertThatThrownBy(() -> service.create(u.id(), new CreateApplicationCommand("Stripe", "Backend", null, null,
				null, null, 200_000, 150_000, "USD", SalaryPeriod.YEAR, null, null, null, null)))
			.isInstanceOf(BadRequestException.class);
		assertThat(applicationCount(u.id())).isZero();

		var d = service.create(u.id(), new CreateApplicationCommand("Stripe", "Backend", null, null, FoundVia.LINKEDIN,
				null, 150_000, 200_000, "usd", SalaryPeriod.YEAR, null, null, null, null));
		assertThat(d.salaryCurrency()).isEqualTo("USD");
		assertThat(d.foundVia()).isEqualTo(FoundVia.LINKEDIN);
	}

	@Test
	void updateChangingCompanyNameMovesToFoundOrCreatedCompanyAndKeepsStatus() {
		TestUser u = testUsers.create();
		var d = service.create(u.id(), cmd("Stripe", "Backend").withInitial(APPLIED, Instant.parse("2026-10-01T16:00:00Z")));
		var updated = service.update(u.id(), d.id(), new UpdateApplicationCommand("Datadog", "SRE", null, "NYC", null,
				null, null, null, null, null, "notes", null));
		assertThat(updated.companyName()).isEqualTo("Datadog");
		assertThat(updated.companyId()).isNotEqualTo(d.companyId());
		assertThat(updated.title()).isEqualTo("SRE");
		assertThat(updated.status()).isEqualTo(APPLIED);
		assertThat(updated.appliedAt()).isEqualTo(d.appliedAt());
		assertThat(updated.version()).isGreaterThan(d.version());
		assertThat(history(d.id())).hasSize(1);
	}

	@Test
	void otherUsersApplicationIsNotFound() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		var d = service.create(u.id(), cmd("Stripe", "Backend"));
		assertThatThrownBy(() -> service.get(other.id(), d.id())).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> service.requireOwned(other.id(), d.id())).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> service.update(other.id(), d.id(), new UpdateApplicationCommand("Hijack", "Hijack",
				null, null, null, null, null, null, null, null, null, null)))
			.isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> service.delete(other.id(), d.id())).isInstanceOf(NotFoundException.class);
		assertThat(service.get(u.id(), d.id())).isEqualTo(d);
	}

}

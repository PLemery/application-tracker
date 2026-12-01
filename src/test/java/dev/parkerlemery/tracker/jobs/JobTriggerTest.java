package dev.parkerlemery.tracker.jobs;

import static dev.parkerlemery.tracker.support.PageAuth.as;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
@Import(JobTriggerTest.TestJobs.class)
class JobTriggerTest {

	/** {@code app.jobs.token} in application.yml when APP_JOBS_TOKEN is unset. */
	static final String TOKEN = "dev-jobs-token";

	@Autowired
	MockMvcTester mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	@Autowired
	BlockingJob blockingJob;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	private MvcTestResult trigger(String name) {
		return mvc.post().uri("/internal/jobs/" + name).header("X-Job-Token", TOKEN).exchange();
	}

	private String lastStatus(String job) {
		return jdbc.sql("SELECT status FROM job_runs WHERE job_name = ? ORDER BY id DESC LIMIT 1")
			.param(job)
			.query(String.class)
			.single();
	}

	private static void assertUnauthorized(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(401);
	}

	@Test
	void missingOrWrongTokenIs401() throws Exception {
		assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").exchange());
		MvcTestResult wrong = mvc.post().uri("/internal/jobs/test-count").header("X-Job-Token", "nope").exchange();
		assertUnauthorized(wrong);
		assertThat(wrong.getResponse().getContentAsString()).doesNotContain("nope");
		assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").header("X-Job-Token", "").exchange());
		// A prefix of the right token is still wrong.
		assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").header("X-Job-Token", "dev-jobs").exchange());
	}

	@Test
	void runsJobAndRecordsSuccess() {
		MvcTestResult result = trigger("test-count");

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.job").isEqualTo("test-count");
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("SUCCEEDED");
		assertThat(result).bodyJson().extractingPath("$.itemsProcessed").isEqualTo(3);
		assertThat(result).bodyJson().extractingPath("$.durationMs").isNotNull();
		var row = jdbc.sql("""
				SELECT status, items_processed, finished_at IS NOT NULL AS finished, error
				  FROM job_runs WHERE job_name = 'test-count' ORDER BY id DESC LIMIT 1""")
			.query()
			.singleRow();
		assertThat(row).containsEntry("status", "SUCCEEDED")
			.containsEntry("items_processed", 3)
			.containsEntry("finished", true)
			.containsEntry("error", null);
	}

	@Test
	void unknownJobIs404() {
		MvcTestResult result = trigger("no-such-job");
		assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(jdbc.sql("SELECT count(*) FROM job_runs WHERE job_name = 'no-such-job'").query(Long.class).single())
			.isZero();
	}

	@Test
	void failingJobIs500AndRecordedFailed() throws Exception {
		MvcTestResult result = trigger("test-fail");

		assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result.getResponse().getContentAsString()).doesNotContain(FailingJob.MESSAGE);
		var row = jdbc.sql("""
				SELECT status, error, finished_at IS NOT NULL AS finished
				  FROM job_runs WHERE job_name = 'test-fail' ORDER BY id DESC LIMIT 1""")
			.query()
			.singleRow();
		assertThat(row).containsEntry("status", "FAILED").containsEntry("finished", true);
		assertThat(row).containsEntry("error", FailingJob.MESSAGE.substring(0, 2000));
	}

	@Test
	void concurrentRunIs409() throws Exception {
		blockingJob.reset();
		AtomicReference<MvcTestResult> first = new AtomicReference<>();
		Thread runner = new Thread(() -> first.set(trigger("test-block")));
		runner.start();
		try {
			assertThat(blockingJob.started.await(10, TimeUnit.SECONDS)).as("blocking job started").isTrue();

			MvcTestResult second = trigger("test-block");
			assertThat(second).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		}
		finally {
			blockingJob.release.countDown();
			runner.join(Duration.ofSeconds(10));
		}
		assertThat(runner.isAlive()).isFalse();
		assertThat(first.get()).hasStatusOk();
		assertThat(lastStatus("test-block")).isEqualTo("SUCCEEDED");
	}

	@Test
	void staleRunningRowIsAbandonedThenRuns() {
		long staleId = jdbc.sql("""
				INSERT INTO job_runs (job_name, started_at, status) VALUES ('test-count', ?, 'RUNNING')
				RETURNING id""")
			.param(Timestamp.from(clock.instant().minus(Duration.ofMinutes(31))))
			.query(Long.class)
			.single();

		assertThat(trigger("test-count")).hasStatusOk();

		var stale = jdbc.sql("SELECT status, error, finished_at IS NOT NULL AS finished FROM job_runs WHERE id = ?")
			.param(staleId)
			.query()
			.singleRow();
		assertThat(stale).containsEntry("status", "FAILED")
			.containsEntry("error", "abandoned")
			.containsEntry("finished", true);
		assertThat(lastStatus("test-count")).isEqualTo("SUCCEEDED");
	}

	@Test
	void internalPathsDoNotAcceptSessionOrJwt() {
		TestUser user = testUsers.create();
		assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").with(apiAuth.bearer(user)).exchange());
		assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").with(as(user)).exchange());
	}

	@Test
	void otherRequestsDoNotNeedAJobToken() {
		TestUser user = testUsers.create();
		assertThat(mvc.get().uri("/api/v1/applications").with(apiAuth.bearer(user))).hasStatusOk();
		assertThat(mvc.get().uri("/login")).hasStatusOk();
	}

	@Nested
	@TestPropertySource(properties = "app.jobs.token=")
	class BlankConfiguredToken {

		@Test
		void blankConfiguredTokenRejectsEverything() {
			assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").exchange());
			assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").header("X-Job-Token", "").exchange());
			assertUnauthorized(mvc.post().uri("/internal/jobs/test-count").header("X-Job-Token", TOKEN).exchange());
		}

	}

	static class CountingJob implements TriggeredJob {

		@Override
		public String name() {
			return "test-count";
		}

		@Override
		public int run() {
			return 3;
		}

	}

	static class FailingJob implements TriggeredJob {

		/** Longer than the 2000-char error column limit, so truncation is visible. */
		static final String MESSAGE = "internal detail that must not reach the client " + "x".repeat(3000);

		@Override
		public String name() {
			return "test-fail";
		}

		@Override
		public int run() {
			throw new IllegalStateException(MESSAGE);
		}

	}

	static class BlockingJob implements TriggeredJob {

		volatile CountDownLatch started = new CountDownLatch(1);

		volatile CountDownLatch release = new CountDownLatch(1);

		void reset() {
			started = new CountDownLatch(1);
			release = new CountDownLatch(1);
		}

		@Override
		public String name() {
			return "test-block";
		}

		@Override
		public int run() {
			started.countDown();
			try {
				if (!release.await(30, TimeUnit.SECONDS)) {
					throw new IllegalStateException("test-block was never released");
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return 1;
		}

	}

	/** Test-only jobs; imported only by this class, so no other test context sees them. */
	@TestConfiguration(proxyBeanMethods = false)
	static class TestJobs {

		@Bean
		CountingJob countingJob() {
			return new CountingJob();
		}

		@Bean
		FailingJob failingJob() {
			return new FailingJob();
		}

		@Bean
		BlockingJob blockingJob() {
			return new BlockingJob();
		}

	}

}

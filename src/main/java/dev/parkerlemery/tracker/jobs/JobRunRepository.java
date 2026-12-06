package dev.parkerlemery.tracker.jobs;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code job_runs} table. Times are always passed in (from the injected {@code Clock}), never
 * taken from the database's {@code now()}. Callers own the transactions.
 */
@Repository
public class JobRunRepository {

	private final JdbcClient jdbc;

	JobRunRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Marks this job's RUNNING rows started before {@code cutoff} as FAILED "abandoned". */
	int abandonStale(String job, Instant cutoff, Instant now) {
		return jdbc.sql("""
				UPDATE job_runs SET status = 'FAILED', error = 'abandoned', finished_at = :now
				 WHERE job_name = :job AND status = 'RUNNING' AND started_at < :cutoff""")
			.param("now", Timestamp.from(now))
			.param("job", job)
			.param("cutoff", Timestamp.from(cutoff))
			.update();
	}

	/**
	 * Inserts a RUNNING row and returns its id. Throws
	 * {@link org.springframework.dao.DuplicateKeyException} when the job already has one.
	 */
	long start(String job, Instant startedAt) {
		return jdbc.sql("INSERT INTO job_runs (job_name, started_at, status) VALUES (:job, :startedAt, 'RUNNING') "
				+ "RETURNING id")
			.param("job", job)
			.param("startedAt", Timestamp.from(startedAt))
			.query(Long.class)
			.single();
	}

	void succeed(long id, int itemsProcessed, Instant finishedAt) {
		jdbc.sql("UPDATE job_runs SET status = 'SUCCEEDED', items_processed = :items, finished_at = :finishedAt "
				+ "WHERE id = :id")
			.param("items", itemsProcessed)
			.param("finishedAt", Timestamp.from(finishedAt))
			.param("id", id)
			.update();
	}

	void fail(long id, String error, Instant finishedAt) {
		jdbc.sql("UPDATE job_runs SET status = 'FAILED', error = :error, finished_at = :finishedAt WHERE id = :id")
			.param("error", error)
			.param("finishedAt", Timestamp.from(finishedAt))
			.param("id", id)
			.update();
	}

	/** When the latest successful run of this job finished, for jobs that catch up since then. */
	public Optional<Instant> lastSuccess(String job) {
		return jdbc.sql("""
				SELECT finished_at FROM job_runs
				 WHERE job_name = :job AND status = 'SUCCEEDED'
				 ORDER BY finished_at DESC LIMIT 1""")
			.param("job", job)
			.query(Timestamp.class)
			.optional()
			.map(Timestamp::toInstant);
	}

}

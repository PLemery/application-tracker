package dev.parkerlemery.tracker.jobs;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.common.NotFoundException;

/**
 * Runs a {@link TriggeredJob} by name and records it in {@code job_runs}. Deliberately not
 * {@code @Transactional}: the RUNNING insert and each status update commit on their own, and the
 * job runs outside them, so a FAILED row survives the job's exception.
 */
@Service
public class JobRunner {

	static final Duration ABANDONED_AFTER = Duration.ofMinutes(30);

	static final int MAX_ERROR_LENGTH = 2000;

	private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

	private final Map<String, TriggeredJob> jobs;

	private final JobRunRepository runs;

	private final TransactionTemplate tx;

	private final Clock clock;

	/** Fails startup if two jobs share a name. */
	JobRunner(List<TriggeredJob> jobs, JobRunRepository runs, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.jobs = jobs.stream().collect(Collectors.toUnmodifiableMap(TriggeredJob::name, Function.identity()));
		this.runs = runs;
		this.tx = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	public JobRunResult run(String name) {
		TriggeredJob job = jobs.get(name);
		if (job == null) {
			throw new NotFoundException("Job");
		}
		Instant start = clock.instant();
		tx.executeWithoutResult(status -> runs.abandonStale(name, start.minus(ABANDONED_AFTER), start));
		long runId;
		try {
			runId = tx.execute(status -> runs.start(name, start));
		}
		catch (DuplicateKeyException ex) {
			throw new JobAlreadyRunningException(name);
		}

		int items;
		try {
			items = job.run();
		}
		catch (RuntimeException | Error ex) {
			Instant end = clock.instant();
			tx.executeWithoutResult(status -> runs.fail(runId, errorText(ex), end));
			log.warn("Job {} failed after {} ms", name, Duration.between(start, end).toMillis());
			throw ex;
		}
		Instant end = clock.instant();
		tx.executeWithoutResult(status -> runs.succeed(runId, items, end));
		long durationMs = Duration.between(start, end).toMillis();
		log.info("Job {} succeeded: {} items in {} ms", name, items, durationMs);
		return new JobRunResult(name, "SUCCEEDED", items, durationMs);
	}

	private static String errorText(Throwable ex) {
		String text = ex.getMessage() == null ? ex.getClass().getName() : ex.getMessage();
		return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
	}

}

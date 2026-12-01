package dev.parkerlemery.tracker.jobs;

/**
 * A background job run on demand through {@code POST /internal/jobs/{name}}. Each job is a Spring
 * bean; adding a job means adding a bean.
 */
public interface TriggeredJob {

	/** The URL name, unique across jobs. */
	String name();

	/** Does the work and returns the number of items processed. */
	int run();

}

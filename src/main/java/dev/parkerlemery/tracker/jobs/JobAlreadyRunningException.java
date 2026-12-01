package dev.parkerlemery.tracker.jobs;

import dev.parkerlemery.tracker.common.ConflictException;

/** Another run of the same job holds the RUNNING row. */
public class JobAlreadyRunningException extends ConflictException {

	public JobAlreadyRunningException(String job) {
		super("Job " + job + " is already running.");
	}

}

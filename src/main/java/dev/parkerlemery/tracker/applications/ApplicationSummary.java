package dev.parkerlemery.tracker.applications;

import java.time.Instant;

/** One row of the applications list. */
public record ApplicationSummary(long id, String companyName, String title, ApplicationStatus status,
		String location, Instant appliedAt, Instant lastStatusChangeAt, String resumeLabel) {
}

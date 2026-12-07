package dev.parkerlemery.tracker.ingest;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/** One of the owner's applications an email might belong to; {@code companyDomain} may be null. */
public record MatchCandidate(long applicationId, String companyName, String companyDomain, String title,
		ApplicationStatus status) {
}

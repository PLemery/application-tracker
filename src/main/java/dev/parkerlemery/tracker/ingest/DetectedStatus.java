package dev.parkerlemery.tracker.ingest;

import java.util.Optional;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/** What the classifier read in an email: a status, not a status email ({@code IGNORE}), or no idea. */
public enum DetectedStatus {

	APPLIED, OA, INTERVIEW, OFFER, REJECTED, IGNORE, UNKNOWN;

	/** The application status this detection means; empty for {@code IGNORE} and {@code UNKNOWN}. */
	public Optional<ApplicationStatus> toStatus() {
		return switch (this) {
			case APPLIED -> Optional.of(ApplicationStatus.APPLIED);
			case OA -> Optional.of(ApplicationStatus.OA);
			case INTERVIEW -> Optional.of(ApplicationStatus.INTERVIEW);
			case OFFER -> Optional.of(ApplicationStatus.OFFER);
			case REJECTED -> Optional.of(ApplicationStatus.REJECTED);
			case IGNORE, UNKNOWN -> Optional.empty();
		};
	}

}

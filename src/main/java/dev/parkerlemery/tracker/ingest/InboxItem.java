package dev.parkerlemery.tracker.ingest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/**
 * An ingested email as the inbox shows it. {@code applicationLabel} and every candidate's {@code label} read
 * {@code "{Company} — {Title}"}; candidates are only the user's own applications that still exist.
 */
public record InboxItem(long id, String fromAddress, String fromName, String subject, Instant receivedAt,
		String bodyText, InboundEmailState state, DetectedStatus detectedStatus, BigDecimal confidence, String rule,
		String note, String extractedCompany, String extractedTitle, Long applicationId, String applicationLabel,
		List<CandidateView> candidates) {

	public InboxItem {
		candidates = List.copyOf(candidates);
	}

	/** An application the email may be about. */
	public record CandidateView(long applicationId, String label, ApplicationStatus status) {
	}

}

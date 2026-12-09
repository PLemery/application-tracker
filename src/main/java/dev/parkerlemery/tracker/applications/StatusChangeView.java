package dev.parkerlemery.tracker.applications;

import java.time.Instant;

/**
 * One {@code status_history} row, as returned by the history endpoint. {@code inboundEmailId} is the email that
 * caused the change, or null.
 */
public record StatusChangeView(long id, ApplicationStatus oldStatus, ApplicationStatus newStatus, Instant occurredAt,
		Instant recordedAt, ChangedBy changedBy, boolean correction, boolean undo, Long revertedById,
		Long inboundEmailId) {

	static StatusChangeView of(StatusHistoryEntry e) {
		return new StatusChangeView(e.getId(), e.getOldStatus(), e.getNewStatus(), e.getOccurredAt(),
				e.getRecordedAt(), e.getChangedBy(), e.isCorrection(), e.isUndo(), e.getRevertedById(),
				e.getInboundEmailId());
	}

}

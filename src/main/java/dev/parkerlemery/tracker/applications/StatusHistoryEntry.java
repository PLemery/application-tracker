package dev.parkerlemery.tracker.applications;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One status transition. Immutable once written, apart from {@code revertedById} (set by an undo). */
@Entity
@Table(name = "status_history")
public class StatusHistoryEntry {

	/**
	 * SQL predicate for an <em>effective</em> row: one that still counts toward the application's
	 * story (not an undo row, and not reverted by one). Used by the status service and the stats
	 * queries; {@link #EFFECTIVE_JPQL} is the same predicate for alias {@code e} in JPQL.
	 */
	public static final String EFFECTIVE_SQL = "is_undo = false AND reverted_by_id IS NULL";

	/** {@link #EFFECTIVE_SQL} for a JPQL query whose {@code StatusHistoryEntry} alias is {@code e}. */
	public static final String EFFECTIVE_JPQL = "e.undo = false AND e.revertedById IS NULL";

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "application_id", nullable = false, updatable = false)
	private Long applicationId;

	@Enumerated(EnumType.STRING)
	@Column(name = "old_status", updatable = false)
	private ApplicationStatus oldStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "new_status", nullable = false, updatable = false)
	private ApplicationStatus newStatus;

	@Column(name = "occurred_at", nullable = false, updatable = false)
	private Instant occurredAt;

	@Column(name = "recorded_at", nullable = false, updatable = false)
	private Instant recordedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "changed_by", nullable = false, updatable = false)
	private ChangedBy changedBy;

	@Column(name = "is_correction", nullable = false, updatable = false)
	private boolean correction;

	@Column(name = "is_undo", nullable = false, updatable = false)
	private boolean undo;

	@Column(name = "reverted_by_id")
	private Long revertedById;

	@Column(name = "inbound_email_id", updatable = false)
	private Long inboundEmailId;

	protected StatusHistoryEntry() {
	}

	StatusHistoryEntry(Long applicationId, ApplicationStatus oldStatus, ApplicationStatus newStatus,
			Instant occurredAt, Instant recordedAt, ChangedBy changedBy, boolean correction, boolean undo,
			Long inboundEmailId) {
		this.applicationId = applicationId;
		this.oldStatus = oldStatus;
		this.newStatus = newStatus;
		this.occurredAt = occurredAt;
		this.recordedAt = recordedAt;
		this.changedBy = changedBy;
		this.correction = correction;
		this.undo = undo;
		this.inboundEmailId = inboundEmailId;
	}

	/**
	 * The row written when an application is created: no old status. {@code inboundEmailId} is the email that
	 * created it, or null.
	 */
	static StatusHistoryEntry creation(long applicationId, ApplicationStatus status, Instant occurredAt,
			Instant recordedAt, ChangedBy changedBy, Long inboundEmailId) {
		return new StatusHistoryEntry(applicationId, null, status, occurredAt, recordedAt, changedBy, false, false,
				inboundEmailId);
	}

	/** Undo: links this row to the undo row that reverted it. */
	void markRevertedBy(long undoRowId) {
		this.revertedById = undoRowId;
	}

	public Long getId() {
		return id;
	}

	public Long getApplicationId() {
		return applicationId;
	}

	public ApplicationStatus getOldStatus() {
		return oldStatus;
	}

	public ApplicationStatus getNewStatus() {
		return newStatus;
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

	public Instant getRecordedAt() {
		return recordedAt;
	}

	public ChangedBy getChangedBy() {
		return changedBy;
	}

	public boolean isCorrection() {
		return correction;
	}

	public boolean isUndo() {
		return undo;
	}

	public Long getRevertedById() {
		return revertedById;
	}

	public Long getInboundEmailId() {
		return inboundEmailId;
	}

}

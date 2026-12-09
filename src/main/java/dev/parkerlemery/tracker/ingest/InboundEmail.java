package dev.parkerlemery.tracker.ingest;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * An email read from the job folder. The message fields never change after insert; the outcome
 * fields change only through {@link #recordOutcome}, {@link #resolve}, {@link #markReopened} and {@link #requeue}.
 */
@Entity
@Table(name = "inbound_emails")
public class InboundEmail {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "message_id", nullable = false, updatable = false)
	private String messageId;

	@Column(name = "from_address", nullable = false, updatable = false)
	private String fromAddress;

	@Column(name = "from_name", updatable = false)
	private String fromName;

	@Column(nullable = false, updatable = false)
	private String subject;

	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	@Column(name = "body_text", nullable = false, updatable = false)
	private String bodyText;

	@Column(name = "is_bulk", nullable = false, updatable = false)
	private boolean bulk;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private InboundEmailState state;

	@Enumerated(EnumType.STRING)
	@Column(name = "detected_status")
	private DetectedStatus detectedStatus;

	@Column(precision = 3, scale = 2)
	private BigDecimal confidence;

	private String rule;

	@Column(name = "extracted_company")
	private String extractedCompany;

	@Column(name = "extracted_title")
	private String extractedTitle;

	@Column(name = "application_id")
	private Long applicationId;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "candidate_ids")
	private Long[] candidateIds;

	private String note;

	@Column(name = "fetched_at", nullable = false, updatable = false)
	private Instant fetchedAt;

	@Column(name = "processed_at")
	private Instant processedAt;

	/** When the user last sent it back to review; {@code email-requeue} leaves such emails alone. */
	@Column(name = "reopened_at")
	private Instant reopenedAt;

	@Version
	private long version;

	protected InboundEmail() {
	}

	/** A new {@code RECEIVED} email. Its received time is the message's sent time, clamped as {@link #receivedAt}. */
	public InboundEmail(long userId, EmailMessage message, Instant fetchedAt) {
		this.userId = userId;
		this.messageId = message.messageId();
		this.fromAddress = message.fromAddress();
		this.fromName = message.fromName();
		this.subject = message.subject();
		this.receivedAt = receivedAt(message.sentAt(), fetchedAt);
		this.bodyText = message.bodyText();
		this.bulk = message.bulk();
		this.fetchedAt = fetchedAt;
		this.state = InboundEmailState.RECEIVED;
	}

	/**
	 * The stored received time: the {@code Date} header, but never later than the fetch (the sender
	 * controls that header, so a future date is not believed), and the fetch time when it is missing.
	 */
	static Instant receivedAt(Instant sentAt, Instant fetchedAt) {
		return sentAt == null || sentAt.isAfter(fetchedAt) ? fetchedAt : sentAt;
	}

	/** The pipeline's verdict on a {@code RECEIVED} email. */
	void recordOutcome(InboundEmailState state, DetectedStatus detected, BigDecimal confidence, String rule,
			String extractedCompany, String extractedTitle, Long applicationId, Long[] candidateIds, String note,
			Instant processedAt) {
		this.state = state;
		this.detectedStatus = detected;
		this.confidence = confidence;
		this.rule = rule;
		this.extractedCompany = extractedCompany;
		this.extractedTitle = extractedTitle;
		this.applicationId = applicationId;
		this.candidateIds = candidateIds == null ? null : candidateIds.clone();
		this.note = note;
		this.processedAt = processedAt;
	}

	/** The user's decision on an email waiting for review. */
	void resolve(InboundEmailState state, Long applicationId, String note, Instant at) {
		this.state = state;
		this.applicationId = applicationId;
		this.note = note;
		this.processedAt = at;
	}

	/** Records that the user sent it back to review (kept for good: the user has touched this email). */
	void markReopened(Instant at) {
		this.reopenedAt = at;
	}

	/** Back to {@code RECEIVED} with no outcome, so the pipeline processes it again. */
	void requeue() {
		this.state = InboundEmailState.RECEIVED;
		this.detectedStatus = null;
		this.confidence = null;
		this.rule = null;
		this.extractedCompany = null;
		this.extractedTitle = null;
		this.applicationId = null;
		this.candidateIds = null;
		this.note = null;
		this.processedAt = null;
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public String getMessageId() {
		return messageId;
	}

	public String getFromAddress() {
		return fromAddress;
	}

	public String getFromName() {
		return fromName;
	}

	public String getSubject() {
		return subject;
	}

	public Instant getReceivedAt() {
		return receivedAt;
	}

	public String getBodyText() {
		return bodyText;
	}

	/** Whether it was sent as bulk mail (list headers). */
	public boolean isBulk() {
		return bulk;
	}

	public InboundEmailState getState() {
		return state;
	}

	public DetectedStatus getDetectedStatus() {
		return detectedStatus;
	}

	public BigDecimal getConfidence() {
		return confidence;
	}

	public String getRule() {
		return rule;
	}

	public String getExtractedCompany() {
		return extractedCompany;
	}

	public String getExtractedTitle() {
		return extractedTitle;
	}

	public Long getApplicationId() {
		return applicationId;
	}

	/** A copy, so callers cannot change the entity's array in place. */
	public Long[] getCandidateIds() {
		return candidateIds == null ? null : candidateIds.clone();
	}

	public String getNote() {
		return note;
	}

	public Instant getFetchedAt() {
		return fetchedAt;
	}

	public Instant getProcessedAt() {
		return processedAt;
	}

	public Instant getReopenedAt() {
		return reopenedAt;
	}

	public long getVersion() {
		return version;
	}

}

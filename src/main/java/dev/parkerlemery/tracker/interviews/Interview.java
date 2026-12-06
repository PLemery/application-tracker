package dev.parkerlemery.tracker.interviews;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Owned through its application: every lookup joins {@code applications.user_id}. */
@Entity
@Table(name = "interviews")
public class Interview {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "application_id", nullable = false, updatable = false)
	private Long applicationId;

	@Column(name = "scheduled_at", nullable = false)
	private Instant scheduledAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private InterviewType type;

	private String notes;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Interview() {
	}

	Interview(Long applicationId, Instant createdAt) {
		this.applicationId = applicationId;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public Long getApplicationId() {
		return applicationId;
	}

	public Instant getScheduledAt() {
		return scheduledAt;
	}

	public InterviewType getType() {
		return type;
	}

	public String getNotes() {
		return notes;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void update(Instant scheduledAt, InterviewType type, String notes) {
		this.scheduledAt = scheduledAt;
		this.type = type;
		this.notes = notes;
	}

}

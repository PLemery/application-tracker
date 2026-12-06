package dev.parkerlemery.tracker.resumes;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "resumes")
public class Resume {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(nullable = false)
	private String label;

	@Column(name = "file_url")
	private String fileUrl;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Resume() {
	}

	Resume(Long userId, Instant createdAt) {
		this.userId = userId;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public String getLabel() {
		return label;
	}

	public String getFileUrl() {
		return fileUrl;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void update(String label, String fileUrl) {
		this.label = label;
		this.fileUrl = fileUrl;
	}

}

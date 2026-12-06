package dev.parkerlemery.tracker.companies;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Owned through its company: every lookup joins {@code companies.user_id}. */
@Entity
@Table(name = "contacts")
public class Contact {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "company_id", nullable = false, updatable = false)
	private Long companyId;

	@Column(nullable = false)
	private String name;

	private String email;

	private String role;

	@Column(name = "linkedin_url")
	private String linkedinUrl;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Contact() {
	}

	Contact(Long companyId, Instant createdAt) {
		this.companyId = companyId;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public Long getCompanyId() {
		return companyId;
	}

	public String getName() {
		return name;
	}

	public String getEmail() {
		return email;
	}

	public String getRole() {
		return role;
	}

	public String getLinkedinUrl() {
		return linkedinUrl;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void update(String name, String email, String role, String linkedinUrl) {
		this.name = name;
		this.email = email;
		this.role = role;
		this.linkedinUrl = linkedinUrl;
	}

}

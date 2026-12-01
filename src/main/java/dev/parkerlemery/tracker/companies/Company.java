package dev.parkerlemery.tracker.companies;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Created only through {@link CompanyService#findOrCreate}, never via {@code new} + save. */
@Entity
@Table(name = "companies")
public class Company {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(nullable = false)
	private String name;

	private String domain;

	private String website;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Company() {
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public String getName() {
		return name;
	}

	public String getDomain() {
		return domain;
	}

	public String getWebsite() {
		return website;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void update(String name, String domain, String website) {
		this.name = name;
		this.domain = domain;
		this.website = website;
	}

}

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
import jakarta.persistence.Version;

/**
 * A job application. {@code search_vector} (generated) and {@code posting_closed_at} are not
 * mapped. The status fields change only through {@link #recordInitialStatus} at creation and
 * {@link #applyDerivedStatus}, which only {@link ApplicationStatusService} calls; {@link #updateDetails}
 * never touches them.
 */
@Entity
@Table(name = "applications")
public class JobApplication {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "company_id", nullable = false)
	private Long companyId;

	@Column(name = "resume_id")
	private Long resumeId;

	@Column(nullable = false)
	private String title;

	@Column(name = "job_url")
	private String jobUrl;

	private String location;

	@Enumerated(EnumType.STRING)
	@Column(name = "found_via")
	private FoundVia foundVia;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ApplicationStatus status;

	@Column(name = "salary_min")
	private Integer salaryMin;

	@Column(name = "salary_max")
	private Integer salaryMax;

	@Column(name = "salary_currency")
	private String salaryCurrency;

	@Enumerated(EnumType.STRING)
	@Column(name = "salary_period")
	private SalaryPeriod salaryPeriod;

	private String notes;

	@Column(name = "description_snapshot")
	private String descriptionSnapshot;

	@Column(name = "applied_at")
	private Instant appliedAt;

	@Column(name = "last_status_change_at", nullable = false)
	private Instant lastStatusChangeAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Version
	@Column(nullable = false)
	private long version;

	protected JobApplication() {
	}

	JobApplication(Long userId, Instant createdAt) {
		this.userId = userId;
		this.createdAt = createdAt;
		this.updatedAt = createdAt;
	}

	void recordInitialStatus(ApplicationStatus status, Instant at) {
		this.status = status;
		this.lastStatusChangeAt = at;
		this.appliedAt = status == ApplicationStatus.APPLIED ? at : null;
	}

	/**
	 * Sets the status fields recomputed from the history. Only {@link ApplicationStatusService}
	 * calls this; always changes {@code updatedAt}, so the {@code @Version} increments.
	 */
	void applyDerivedStatus(ApplicationStatus status, Instant appliedAt, Instant lastStatusChangeAt, Instant now) {
		this.status = status;
		this.appliedAt = appliedAt;
		this.lastStatusChangeAt = lastStatusChangeAt;
		this.updatedAt = now;
	}

	/** Replaces the title alone (an email named the role of an application created without one). */
	void renameTitle(String title, Instant now) {
		this.title = title;
		this.updatedAt = now;
	}

	void updateDetails(long companyId, ApplicationFields f, Instant now) {
		this.companyId = companyId;
		this.resumeId = f.resumeId();
		this.title = f.title();
		this.jobUrl = f.jobUrl();
		this.location = f.location();
		this.foundVia = f.foundVia();
		this.salaryMin = f.salaryMin();
		this.salaryMax = f.salaryMax();
		this.salaryCurrency = f.salaryCurrency();
		this.salaryPeriod = f.salaryPeriod();
		this.notes = f.notes();
		this.descriptionSnapshot = f.descriptionSnapshot();
		this.updatedAt = now;
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public Long getCompanyId() {
		return companyId;
	}

	public Long getResumeId() {
		return resumeId;
	}

	public String getTitle() {
		return title;
	}

	public String getJobUrl() {
		return jobUrl;
	}

	public String getLocation() {
		return location;
	}

	public FoundVia getFoundVia() {
		return foundVia;
	}

	public ApplicationStatus getStatus() {
		return status;
	}

	public Integer getSalaryMin() {
		return salaryMin;
	}

	public Integer getSalaryMax() {
		return salaryMax;
	}

	public String getSalaryCurrency() {
		return salaryCurrency;
	}

	public SalaryPeriod getSalaryPeriod() {
		return salaryPeriod;
	}

	public String getNotes() {
		return notes;
	}

	public String getDescriptionSnapshot() {
		return descriptionSnapshot;
	}

	public Instant getAppliedAt() {
		return appliedAt;
	}

	public Instant getLastStatusChangeAt() {
		return lastStatusChangeAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public long getVersion() {
		return version;
	}

}

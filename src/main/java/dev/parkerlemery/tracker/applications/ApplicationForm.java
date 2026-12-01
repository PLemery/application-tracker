package dev.parkerlemery.tracker.applications;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

/**
 * The add/edit application page form: the {@link CreateApplicationCommand} fields, with the initial
 * status time as a date ({@code statusDate}, ISO {@code yyyy-MM-dd} in the user's timezone, see
 * {@link StatusDates}). The edit page ignores {@code initialStatus} and {@code statusDate}.
 */
public class ApplicationForm {

	@NotBlank
	@Size(max = 200)
	private String companyName;

	@NotBlank
	@Size(max = 200)
	private String title;

	@HttpUrl
	@Size(max = 2000)
	private String jobUrl;

	@Size(max = 200)
	private String location;

	private FoundVia foundVia;

	private Long resumeId;

	@PositiveOrZero
	private Integer salaryMin;

	@PositiveOrZero
	private Integer salaryMax;

	@Pattern(regexp = ApplicationFields.CURRENCY_REGEX, flags = Pattern.Flag.CASE_INSENSITIVE,
			message = ApplicationFields.CURRENCY_MESSAGE)
	private String salaryCurrency;

	private SalaryPeriod salaryPeriod;

	@Size(max = 20_000)
	private String notes;

	@Size(max = 100_000)
	private String descriptionSnapshot;

	private ApplicationStatus initialStatus;

	private String statusDate;

	/** A blank add form: status SAVED, dated today in {@code zone}. */
	static ApplicationForm blank(ZoneId zone, Clock clock) {
		ApplicationForm form = new ApplicationForm();
		form.initialStatus = ApplicationStatus.SAVED;
		form.statusDate = LocalDate.ofInstant(clock.instant(), zone).toString();
		return form;
	}

	/** An edit form holding the application's current fields. */
	static ApplicationForm of(ApplicationDetails a) {
		ApplicationForm form = new ApplicationForm();
		form.companyName = a.companyName();
		form.title = a.title();
		form.jobUrl = a.jobUrl();
		form.location = a.location();
		form.foundVia = a.foundVia();
		form.resumeId = a.resumeId();
		form.salaryMin = a.salaryMin();
		form.salaryMax = a.salaryMax();
		form.salaryCurrency = a.salaryCurrency();
		form.salaryPeriod = a.salaryPeriod();
		form.notes = a.notes();
		form.descriptionSnapshot = a.descriptionSnapshot();
		return form;
	}

	/**
	 * @throws dev.parkerlemery.tracker.common.BadRequestException if {@code statusDate} is in the
	 * future or not a date; the message is meant for the {@code statusDate} field
	 */
	CreateApplicationCommand toCreateCommand(ZoneId zone, Clock clock) {
		return new CreateApplicationCommand(companyName, title, jobUrl, location, foundVia, resumeId, salaryMin,
				salaryMax, salaryCurrency, salaryPeriod, notes, descriptionSnapshot, initialStatus,
				StatusDates.toInstant(statusDate, zone, clock));
	}

	UpdateApplicationCommand toUpdateCommand() {
		return new UpdateApplicationCommand(companyName, title, jobUrl, location, foundVia, resumeId, salaryMin,
				salaryMax, salaryCurrency, salaryPeriod, notes, descriptionSnapshot);
	}

	public String getCompanyName() {
		return companyName;
	}

	public void setCompanyName(String companyName) {
		this.companyName = companyName;
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public String getJobUrl() {
		return jobUrl;
	}

	public void setJobUrl(String jobUrl) {
		this.jobUrl = jobUrl;
	}

	public String getLocation() {
		return location;
	}

	public void setLocation(String location) {
		this.location = location;
	}

	public FoundVia getFoundVia() {
		return foundVia;
	}

	public void setFoundVia(FoundVia foundVia) {
		this.foundVia = foundVia;
	}

	public Long getResumeId() {
		return resumeId;
	}

	public void setResumeId(Long resumeId) {
		this.resumeId = resumeId;
	}

	public Integer getSalaryMin() {
		return salaryMin;
	}

	public void setSalaryMin(Integer salaryMin) {
		this.salaryMin = salaryMin;
	}

	public Integer getSalaryMax() {
		return salaryMax;
	}

	public void setSalaryMax(Integer salaryMax) {
		this.salaryMax = salaryMax;
	}

	public String getSalaryCurrency() {
		return salaryCurrency;
	}

	public void setSalaryCurrency(String salaryCurrency) {
		this.salaryCurrency = salaryCurrency;
	}

	public SalaryPeriod getSalaryPeriod() {
		return salaryPeriod;
	}

	public void setSalaryPeriod(SalaryPeriod salaryPeriod) {
		this.salaryPeriod = salaryPeriod;
	}

	public String getNotes() {
		return notes;
	}

	public void setNotes(String notes) {
		this.notes = notes;
	}

	public String getDescriptionSnapshot() {
		return descriptionSnapshot;
	}

	public void setDescriptionSnapshot(String descriptionSnapshot) {
		this.descriptionSnapshot = descriptionSnapshot;
	}

	public ApplicationStatus getInitialStatus() {
		return initialStatus;
	}

	public void setInitialStatus(ApplicationStatus initialStatus) {
		this.initialStatus = initialStatus;
	}

	public String getStatusDate() {
		return statusDate;
	}

	public void setStatusDate(String statusDate) {
		this.statusDate = statusDate;
	}

}

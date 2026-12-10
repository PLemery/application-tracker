package dev.parkerlemery.tracker.applications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.companies.Company;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.resumes.ResumeService;

@Service
public class JobApplicationService {

	static final String DUPLICATE_JOB_URL = "You already have an application for this job URL";

	private static final String JOB_URL_CONSTRAINT = "applications_user_job_url_uq";

	/** Tolerance for clock skew between the client and the server when backdating a status. */
	private static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(1);

	private final JobApplicationRepository applications;

	private final StatusHistoryRepository history;

	private final CompanyService companies;

	private final ResumeService resumes;

	private final DemoLimits demoLimits;

	private final Clock clock;

	JobApplicationService(JobApplicationRepository applications, StatusHistoryRepository history,
			CompanyService companies, ResumeService resumes, DemoLimits demoLimits, Clock clock) {
		this.applications = applications;
		this.history = history;
		this.companies = companies;
		this.resumes = resumes;
		this.demoLimits = demoLimits;
		this.clock = clock;
	}

	@Transactional
	public ApplicationDetails create(long userId, CreateApplicationCommand cmd) {
		return create(userId, cmd, ChangedBy.MANUAL, null);
	}

	/**
	 * Same as {@link #create}, for an application read out of an email: the creation history row records
	 * {@code EMAIL} as its source and links the email.
	 */
	@Transactional
	public ApplicationDetails createFromEmail(long userId, CreateApplicationCommand cmd, long inboundEmailId) {
		return create(userId, cmd, ChangedBy.EMAIL, inboundEmailId);
	}

	private ApplicationDetails create(long userId, CreateApplicationCommand cmd, ChangedBy changedBy,
			Long inboundEmailId) {
		ApplicationFields fields = cmd.fields();
		Instant now = now();
		ApplicationStatus initialStatus = cmd.initialStatus() == null ? ApplicationStatus.SAVED : cmd.initialStatus();
		Instant initialStatusAt = cmd.initialStatusAt() == null ? now
				: cmd.initialStatusAt().truncatedTo(ChronoUnit.MICROS);
		if (initialStatusAt.isAfter(now.plus(FUTURE_TOLERANCE))) {
			throw new BadRequestException("The status date cannot be in the future");
		}
		demoLimits.checkText(userId, fields.notes(), fields.descriptionSnapshot());
		String resumeLabel = resumeLabel(userId, fields.resumeId());
		rejectDuplicateJobUrl(userId, fields.jobUrl(), null);
		demoLimits.requireRoomFor(userId, DemoLimits.Kind.APPLICATIONS);
		Company company = companies.findOrCreate(userId, fields.companyName());

		JobApplication application = new JobApplication(userId, now);
		application.updateDetails(company.getId(), fields, now);
		application.recordInitialStatus(initialStatus, initialStatusAt);
		saveAndFlush(application);
		history.saveAndFlush(StatusHistoryEntry.creation(application.getId(), initialStatus, initialStatusAt, now,
				changedBy, inboundEmailId));
		return details(application, company.getName(), resumeLabel);
	}

	@Transactional(readOnly = true)
	public ApplicationDetails get(long userId, long id) {
		JobApplication application = requireOwned(userId, id);
		return details(application, companies.requireOwned(userId, application.getCompanyId()).getName(),
				resumeLabel(userId, application.getResumeId()));
	}

	/** Edits everything except the status, which changes only through the status service. */
	@Transactional
	public ApplicationDetails update(long userId, long id, UpdateApplicationCommand cmd) {
		JobApplication application = requireOwned(userId, id);
		ApplicationFields fields = cmd.fields();
		demoLimits.checkText(userId, fields.notes(), fields.descriptionSnapshot());
		String resumeLabel = resumeLabel(userId, fields.resumeId());
		rejectDuplicateJobUrl(userId, fields.jobUrl(), application.getId());
		// Idempotent: an unchanged name (in any case/spacing) resolves to the same company.
		Company company = companies.findOrCreate(userId, fields.companyName());
		application.updateDetails(company.getId(), fields, now());
		saveAndFlush(application);
		return details(application, company.getName(), resumeLabel);
	}

	/**
	 * Gives an application the title {@code title} only if its title is still {@code placeholder}. Returns whether
	 * it changed.
	 */
	@Transactional
	public boolean fillPlaceholderTitle(long userId, long id, String placeholder, String title) {
		JobApplication application = requireOwned(userId, id);
		if (title == null || title.isBlank() || !placeholder.equalsIgnoreCase(application.getTitle().strip())) {
			return false;
		}
		application.renameTitle(title.strip(), now());
		saveAndFlush(application);
		return true;
	}

	@Transactional
	public void delete(long userId, long id) {
		applications.delete(requireOwned(userId, id));
	}

	@Transactional(readOnly = true)
	public JobApplication requireOwned(long userId, long id) {
		return applications.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("Application"));
	}

	private String resumeLabel(long userId, Long resumeId) {
		return resumeId == null ? null : resumes.requireOwned(userId, resumeId).getLabel();
	}

	private void rejectDuplicateJobUrl(long userId, String jobUrl, Long selfId) {
		if (jobUrl == null) {
			return;
		}
		applications.findByUserIdAndJobUrl(userId, jobUrl)
			.filter(existing -> !existing.getId().equals(selfId))
			.ifPresent(existing -> {
				throw new ConflictException(DUPLICATE_JOB_URL);
			});
	}

	/**
	 * Flushes so a concurrent duplicate job URL (lost race past the pre-check) surfaces here. The
	 * Postgres transaction is then aborted, so this never continues in it: the ConflictException
	 * propagates out of the public {@code @Transactional} method and the transaction rolls back.
	 */
	private void saveAndFlush(JobApplication application) {
		try {
			applications.saveAndFlush(application);
		}
		catch (DataIntegrityViolationException ex) {
			if (violates(ex, JOB_URL_CONSTRAINT)) {
				throw new ConflictException(DUPLICATE_JOB_URL);
			}
			throw ex;
		}
	}

	private static boolean violates(Throwable ex, String constraint) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t instanceof ConstraintViolationException cve && constraint.equals(cve.getConstraintName())) {
				return true;
			}
		}
		return false;
	}

	/** Postgres stores microseconds; truncating keeps returned views equal to what is re-read. */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private static ApplicationDetails details(JobApplication a, String companyName, String resumeLabel) {
		return new ApplicationDetails(a.getId(), a.getCompanyId(), companyName, a.getResumeId(), resumeLabel,
				a.getTitle(), a.getJobUrl(), a.getLocation(), a.getFoundVia(), a.getStatus(), a.getSalaryMin(),
				a.getSalaryMax(), a.getSalaryCurrency(), a.getSalaryPeriod(), a.getNotes(), a.getDescriptionSnapshot(),
				a.getAppliedAt(), a.getLastStatusChangeAt(), a.getCreatedAt(), a.getUpdatedAt(), a.getVersion());
	}

}

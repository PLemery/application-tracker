package dev.parkerlemery.tracker.demo;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.GHOSTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OFFER;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.WITHDRAWN;
import static dev.parkerlemery.tracker.applications.FoundVia.COMPANY_SITE;
import static dev.parkerlemery.tracker.applications.FoundVia.INDEED;
import static dev.parkerlemery.tracker.applications.FoundVia.JOB_BOARD;
import static dev.parkerlemery.tracker.applications.FoundVia.LINKEDIN;
import static dev.parkerlemery.tracker.applications.FoundVia.RECRUITER;
import static dev.parkerlemery.tracker.applications.FoundVia.REFERRAL;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.FoundVia;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.applications.SalaryPeriod;
import dev.parkerlemery.tracker.auth.User;
import dev.parkerlemery.tracker.auth.UserRepository;
import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.companies.ContactRequest;
import dev.parkerlemery.tracker.companies.ContactService;
import dev.parkerlemery.tracker.ingest.DetectedStatus;
import dev.parkerlemery.tracker.ingest.InboundEmailState;
import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;

/**
 * Wipes and re-seeds the public demo account. The seed is fixed (no randomness) and every time is
 * relative to the injected {@link Clock}, so each reset produces the same data, spread over the
 * last ten weeks. All companies, people and emails are fictional (senders on reserved example
 * domains). The inbox seed shows each outcome: two emails waiting for review (an ambiguous match
 * and a confirmation held back by the rejection safety net), one applied automatically (with its
 * EMAIL history row) and one ignored job alert.
 */
@Service
public class DemoDataService {

	static final int APPLICATION_COUNT = 24;

	private static final String RESUME_V1 = "Backend v1";

	private static final String RESUME_V2 = "Backend v2";

	/** The seed's events happen at local office hours on whole days before today. */
	private static final LocalTime BASE_TIME = LocalTime.of(9, 0);

	private final UserRepository userRepository;

	private final UserService users;

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	private final ResumeService resumes;

	private final InterviewService interviews;

	private final ContactService contacts;

	private final JdbcClient jdbc;

	private final AppProperties properties;

	private final Clock clock;

	@PersistenceContext
	private EntityManager entityManager;

	DemoDataService(UserRepository userRepository, UserService users, JobApplicationService applications,
			ApplicationStatusService statuses, ResumeService resumes, InterviewService interviews,
			ContactService contacts, JdbcClient jdbc, AppProperties properties, Clock clock) {
		this.userRepository = userRepository;
		this.users = users;
		this.applications = applications;
		this.statuses = statuses;
		this.resumes = resumes;
		this.interviews = interviews;
		this.contacts = contacts;
		this.jdbc = jdbc;
		this.properties = properties;
		this.clock = clock;
	}

	/** Whether the demo user exists yet. */
	@Transactional(readOnly = true)
	public boolean demoUserExists() {
		return userRepository.existsByEmailIgnoreCase(properties.demo().email().trim());
	}

	/**
	 * In one transaction: finds (or creates) the demo user, bulk-deletes its inbound emails and
	 * sender rules, then its applications (their interviews and history cascade), then its
	 * companies (contacts cascade) and resumes, and re-seeds. Bulk deletes rather than {@code remove()}: Hibernate flushes inserts before deletes,
	 * so re-seeded names would hit the unique indexes. Returns the number of applications created.
	 */
	@Transactional
	public int reset() {
		return reset(properties.demo().email(), properties.demo().password());
	}

	/**
	 * {@link #reset()} for the account with this email and password; package-private so tests can
	 * aim it elsewhere.
	 */
	@Transactional
	int reset(String email, String password) {
		long userId = demoUserId(email, password);
		entityManager.createQuery("DELETE FROM InboundEmail e WHERE e.userId = :userId")
			.setParameter("userId", userId)
			.executeUpdate();
		entityManager.createQuery("DELETE FROM SenderRule r WHERE r.userId = :userId")
			.setParameter("userId", userId)
			.executeUpdate();
		entityManager.createQuery("DELETE FROM JobApplication a WHERE a.userId = :userId")
			.setParameter("userId", userId)
			.executeUpdate();
		entityManager.createQuery("DELETE FROM Company c WHERE c.userId = :userId")
			.setParameter("userId", userId)
			.executeUpdate();
		entityManager.createQuery("DELETE FROM Resume r WHERE r.userId = :userId")
			.setParameter("userId", userId)
			.executeUpdate();
		entityManager.clear();
		return seed(userId);
	}

	/**
	 * Re-encodes the existing demo account's password when it no longer matches the configured
	 * one. Returns whether it changed; false when the account doesn't exist.
	 */
	@Transactional
	public boolean syncPassword() {
		return syncPassword(properties.demo().email(), properties.demo().password());
	}

	@Transactional
	boolean syncPassword(String email, String password) {
		return userRepository.findByEmailIgnoreCase(email.trim())
			.map(user -> users.syncDemoPassword(requireDemo(user).getId(), password))
			.orElse(false);
	}

	/** Finds or creates the demo user; an existing one gets the configured password (rotation). */
	private long demoUserId(String email, String password) {
		User user = userRepository.findByEmailIgnoreCase(email.trim()).orElse(null);
		if (user == null) {
			return users.createDemoUser(email, password).getId();
		}
		long userId = requireDemo(user).getId();
		users.syncDemoPassword(userId, password);
		return userId;
	}

	/** Never wipe (or re-password) a real account that happens to use the configured demo email. */
	private static User requireDemo(User user) {
		if (!user.isDemo()) {
			throw new IllegalStateException("The account " + user.getEmail() + " exists but is not a demo account");
		}
		return user;
	}

	private int seed(long userId) {
		ZoneId zone = users.timezoneOf(userId);
		LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
		long v1 = resumes.create(userId, new ResumeRequest(RESUME_V1, null)).id();
		long v2 = resumes.create(userId, new ResumeRequest(RESUME_V2, null)).id();

		List<ApplicationDetails> created = new ArrayList<>();
		List<SeedApplication> seeds = seedApplications();
		for (int i = 0; i < seeds.size(); i++) {
			SeedApplication seed = seeds.get(i);
			Long resumeId = seed.resume == null ? null : seed.resume.equals(RESUME_V1) ? v1 : v2;
			// Spread events across the working day so the same day doesn't always show 9:00.
			LocalTime time = BASE_TIME.plusHours(i % 8).plusMinutes((i * 17) % 60);
			created.add(create(userId, seed, resumeId, today, time, zone));
		}

		ApplicationDetails offer = created.get(1);
		ApplicationDetails upcoming = created.get(7);
		ApplicationDetails corrected = created.get(13);
		interviews.create(userId, offer.id(), new InterviewRequest(at(today, 25, LocalTime.of(14, 0), zone),
				InterviewType.TECHNICAL, "Live coding: rate limiter in Java, then a short API design discussion."));
		interviews.create(userId, corrected.id(), new InterviewRequest(at(today, 10, LocalTime.of(11, 0), zone),
				InterviewType.TECHNICAL, "System design: event ingestion pipeline. Went well, asked about backpressure."));
		interviews.create(userId, upcoming.id(),
				new InterviewRequest(today.plusDays(3).atTime(13, 30).atZone(zone).toInstant(), InterviewType.ONSITE,
						"Virtual onsite, four rounds. Review the take-home and prepare questions for the team."));

		contacts.create(userId, offer.companyId(), new ContactRequest("Jordan Avery", "jordan.avery@example.com",
				"Technical Recruiter", null));
		contacts.create(userId, upcoming.companyId(), new ContactRequest("Sam Okafor", "sam.okafor@example.com",
				"Engineering Manager", null));

		for (SeedEmail seed : seedInbox()) {
			Long appId = seed.appIndex == null ? null : created.get(seed.appIndex).id();
			Long[] candidates = seed.candidateIndexes.length == 0 ? null
					: java.util.Arrays.stream(seed.candidateIndexes).mapToObj(i -> created.get(i).id())
						.toArray(Long[]::new);
			insertEmail(userId, seed, at(today, seed.daysAgo, seed.time, zone), appId, candidates);
		}
		return created.size();
	}

	private ApplicationDetails create(long userId, SeedApplication seed, Long resumeId, LocalDate today,
			LocalTime time, ZoneId zone) {
		CreateApplicationCommand cmd = new CreateApplicationCommand(seed.company, seed.title, seed.jobUrl(),
				seed.location, seed.foundVia, resumeId, seed.salaryMin, seed.salaryMax,
				seed.salaryMin == null ? null : "USD", seed.salaryMin == null ? null : SalaryPeriod.YEAR, seed.notes,
				null, seed.initialStatus, at(today, seed.daysAgo, time, zone));
		long id = applications.create(userId, cmd).id();
		for (Step step : seed.steps) {
			Instant occurredAt = step.daysAgo == null ? null : at(today, step.daysAgo, time, zone);
			switch (step.kind) {
				case CHANGE -> statuses.changeStatus(userId, id, step.status, occurredAt, null);
				case SCHEDULER -> statuses.applyAutomated(userId, id, step.status, ChangedBy.SCHEDULER, occurredAt,
						null);
				case CORRECT -> statuses.correctStatus(userId, id, step.status, occurredAt);
				case UNDO -> statuses.undoLastChange(userId, id);
				case EMAIL -> {
					// The email exists first, so the EMAIL history row can point at it.
					long emailId = insertEmail(userId, step.email, occurredAt, id, null);
					statuses.applyAutomated(userId, id, step.status, ChangedBy.EMAIL, occurredAt, emailId);
				}
			}
		}
		return applications.get(userId, id);
	}

	/**
	 * Inserts a processed email received at {@code receivedAt}, fetched and processed five minutes
	 * later. Returns its id.
	 */
	private long insertEmail(long userId, SeedEmail seed, Instant receivedAt, Long appId, Long[] candidates) {
		Timestamp processed = Timestamp.from(receivedAt.plus(Duration.ofMinutes(5)));
		return jdbc.sql("""
				INSERT INTO inbound_emails (user_id, message_id, from_address, from_name, subject, received_at,
				                            body_text, is_bulk, state, detected_status, confidence, rule,
				                            extracted_company, extracted_title, application_id, candidate_ids, note,
				                            fetched_at, processed_at)
				VALUES (:userId, :messageId, :fromAddress, :fromName, :subject, :receivedAt, :body, :bulk, :state,
				        :detected, :confidence, :rule, :company, :title, :appId, :candidates, :note, :processed,
				        :processed)
				RETURNING id""")
			.param("userId", userId)
			.param("messageId", seed.messageId)
			.param("fromAddress", seed.fromAddress)
			.param("fromName", seed.fromName)
			.param("subject", seed.subject)
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("body", seed.body)
			.param("bulk", seed.bulk)
			.param("state", seed.state.name())
			.param("detected", seed.detected.name())
			.param("confidence", seed.confidence)
			.param("rule", seed.rule)
			.param("company", seed.company)
			.param("title", seed.title)
			.param("appId", appId)
			.param("candidates", candidates)
			.param("note", seed.note)
			.param("processed", processed)
			.query(Long.class)
			.single();
	}

	/** A moment {@code daysAgo} whole days before today, in the demo user's timezone. */
	private static Instant at(LocalDate today, int daysAgo, LocalTime time, ZoneId zone) {
		return today.minusDays(daysAgo).atTime(time).atZone(zone).toInstant();
	}

	/**
	 * 24 applications at 8 companies, 3 each. Current statuses: 3 SAVED, 6 APPLIED, 3 OA, 3
	 * INTERVIEW, 1 OFFER, 4 REJECTED, 2 GHOSTED (one by the scheduler), 2 WITHDRAWN. #14 has a
	 * correction and #18 an undone rejection (the undo is recorded now, so it is that app's last
	 * event). #19's rejection came by email (an EMAIL history row linked to it). Interviews attach to
	 * #2, #8 and #14 by index.
	 */
	private static List<SeedApplication> seedApplications() {
		return List.of(
				// 1-3: Northwind Labs
				app("Northwind Labs", "Backend Engineer", "Remote (US)", LINKEDIN, RESUME_V1, 120_000, 145_000,
						"Applied through the careers page. Stack is Java 21 and Postgres.", APPLIED, 68,
						change(REJECTED, 60)),
				app("Northwind Labs", "Platform Engineer", "New York, NY (hybrid)", REFERRAL, RESUME_V2, 140_000,
						165_000, "Referred by a former teammate. Team owns the internal deploy tooling.", APPLIED, 40,
						change(OA, 35), change(INTERVIEW, 28), change(OFFER, 12)),
				app("Northwind Labs", "Senior Backend Engineer", "Remote (US)", COMPANY_SITE, null, null, null,
						"Probably a stretch on years of experience, but the role description fits well.", SAVED, 3),
				// 4-6: Bluefin Analytics
				app("Bluefin Analytics", "Data Platform Engineer", "Boston, MA", LINKEDIN, RESUME_V1, null, null,
						"Easy apply. No reply after the auto-confirmation email.", APPLIED, 66,
						scheduler(GHOSTED, 45)),
				app("Bluefin Analytics", "Software Engineer, Java", "Remote (US)", INDEED, RESUME_V2, 110_000,
						130_000, "Online assessment: two problems, 90 minutes, due within a week.", APPLIED, 30,
						change(OA, 26)),
				app("Bluefin Analytics", "Backend Engineer II", "Boston, MA (hybrid)", COMPANY_SITE, RESUME_V2, null,
						null, null, APPLIED, 9),
				// 7-9: Cedarloop Software
				app("Cedarloop Software", "Java Developer", "Austin, TX", JOB_BOARD, RESUME_V1, 100_000, 120_000,
						"Take-home was a small REST API. Feedback: wanted more tests.", APPLIED, 63, change(OA, 58),
						change(REJECTED, 50)),
				app("Cedarloop Software", "Backend Engineer", "Remote (US)", RECRUITER, RESUME_V2, 130_000, 150_000,
						"Recruiter reached out on LinkedIn. Phone screen went well; onsite scheduled.", APPLIED, 21,
						change(INTERVIEW, 14)),
				app("Cedarloop Software", "API Engineer", "Austin, TX (on-site)", JOB_BOARD, null, null, null,
						"Decided not to apply: fully on-site and relocation isn't an option right now.", SAVED, 6,
						change(WITHDRAWN, 4)),
				// 10-12: Harborlight Health
				app("Harborlight Health", "Software Engineer", "Remote (US)", LINKEDIN, RESUME_V1, 115_000, 135_000,
						"Two interview rounds. They went with a candidate with more healthcare experience.", APPLIED,
						59, change(INTERVIEW, 50), change(REJECTED, 41)),
				app("Harborlight Health", "Backend Developer", "Chicago, IL", INDEED, RESUME_V2, null, null, null,
						APPLIED, 18),
				app("Harborlight Health", "Integration Engineer", "Remote (US)", COMPANY_SITE, null, null, null,
						"HL7/FHIR integrations. Read up on FHIR before applying.", SAVED, 2),
				// 13-15: Quillstone Systems
				app("Quillstone Systems", "Backend Engineer", "Denver, CO", LINKEDIN, RESUME_V1, null, null,
						"Followed up once after two weeks. Nothing since.", APPLIED, 55, change(GHOSTED, 34)),
				app("Quillstone Systems", "Platform Engineer", "Remote (US)", REFERRAL, RESUME_V2, 135_000, 155_000,
						"First call was logged as an assessment by mistake; it was a phone screen.", APPLIED, 24,
						change(OA, 19), correct(INTERVIEW, 18)),
				app("Quillstone Systems", "Software Engineer", "Denver, CO (hybrid)", JOB_BOARD, RESUME_V2, null,
						null, null, APPLIED, 5),
				// 16-18: Pinegrove Payments
				app("Pinegrove Payments", "Backend Engineer", "New York, NY", RECRUITER, RESUME_V1, 125_000, 150_000,
						"Withdrew after the hiring manager round: the team was moving to a different time zone.",
						APPLIED, 52, change(OA, 47), change(INTERVIEW, 40), change(WITHDRAWN, 33)),
				app("Pinegrove Payments", "Payments Engineer", "Remote (US)", LINKEDIN, RESUME_V2, 130_000, 150_000,
						"Assessment covers SQL and a small ledger exercise.", APPLIED, 16, change(OA, 11)),
				app("Pinegrove Payments", "Java Engineer", "New York, NY (hybrid)", COMPANY_SITE, RESUME_V2, null,
						null, "Marked rejected by mistake (that email was for a different role), then undone.",
						APPLIED, 12, change(REJECTED, 10), undo()),
				// 19-21: Tallwater Logistics
				app("Tallwater Logistics", "Backend Engineer", "Atlanta, GA", INDEED, RESUME_V1, null, null,
						"Rejection email two weeks after applying.", APPLIED, 48, email(REJECTED, 38, TALLWATER_REJECTION)),
				app("Tallwater Logistics", "Software Engineer II", "Remote (US)", LINKEDIN, RESUME_V2, 115_000,
						140_000, "Assessment, then a call with the routing team. Waiting on next steps.", APPLIED, 27,
						change(OA, 22), change(INTERVIEW, 17)),
				app("Tallwater Logistics", "Platform Engineer", "Atlanta, GA (hybrid)", COMPANY_SITE, null, null,
						null, null, SAVED, 1),
				// 22-24: Fernway Robotics
				app("Fernway Robotics", "Backend Engineer", "Pittsburgh, PA", JOB_BOARD, RESUME_V1, 120_000, 140_000,
						"Assessment received. Mostly concurrency questions.", APPLIED, 44, change(OA, 37)),
				app("Fernway Robotics", "Software Engineer", "Remote (US)", LINKEDIN, RESUME_V2, null, null, null,
						APPLIED, 8),
				app("Fernway Robotics", "Cloud Engineer", "Pittsburgh, PA (hybrid)", COMPANY_SITE, RESUME_V2,
						125_000, 145_000, "Role is mostly AWS and Terraform.", APPLIED, 3));
	}

	private static SeedApplication app(String company, String title, String location, FoundVia foundVia,
			String resume, Integer salaryMin, Integer salaryMax, String notes, ApplicationStatus initialStatus,
			int daysAgo, Step... steps) {
		return new SeedApplication(company, title, location, foundVia, resume, salaryMin, salaryMax, notes,
				initialStatus, daysAgo, List.of(steps));
	}

	private static Step change(ApplicationStatus to, int daysAgo) {
		return new Step(StepKind.CHANGE, to, daysAgo, null);
	}

	/** An automatic move by an email (stored as {@code AUTO_APPLIED} and linked to the application). */
	private static Step email(ApplicationStatus to, int daysAgo, SeedEmail email) {
		return new Step(StepKind.EMAIL, to, daysAgo, email);
	}

	private static Step scheduler(ApplicationStatus to, int daysAgo) {
		return new Step(StepKind.SCHEDULER, to, daysAgo, null);
	}

	private static Step correct(ApplicationStatus to, int daysAgo) {
		return new Step(StepKind.CORRECT, to, daysAgo, null);
	}

	/** Undoes the previous step; the undo itself is recorded at the current time. */
	private static Step undo() {
		return new Step(StepKind.UNDO, null, null, null);
	}

	private enum StepKind {

		CHANGE, SCHEDULER, CORRECT, UNDO, EMAIL

	}

	private record Step(StepKind kind, ApplicationStatus status, Integer daysAgo, SeedEmail email) {
	}

	/** #19's rejection, applied automatically (received at its step's time: daysAgo and time here are unused). */
	private static final SeedEmail TALLWATER_REJECTION = new SeedEmail("<demo-tallwater-rejection@mail.example>",
			"careers@tallwaterlogistics.example", "Tallwater Logistics Recruiting",
			"Your application to Tallwater Logistics", """
					Hi there,

					Thank you for your interest in the Backend Engineer position at Tallwater Logistics. After careful \
					review, we have decided to move forward with other candidates whose experience more closely \
					matches the role.

					We wish you the best in your search.

					Tallwater Logistics Recruiting""", false, InboundEmailState.AUTO_APPLIED, DetectedStatus.REJECTED,
			new BigDecimal("0.95"), "reject-strong", "Tallwater Logistics", "Backend Engineer", null, new int[0],
			"Moved to Rejected", 38, LocalTime.of(10, 12));

	/**
	 * The rest of the inbox, by application index: an interview invite that matches two Bluefin
	 * applications (#5, #6), a #24 confirmation whose fine print says "unfortunately" (held for
	 * review by the rejection safety net), and an ignored job alert.
	 */
	private static List<SeedEmail> seedInbox() {
		return List.of(new SeedEmail("<demo-bluefin-next-steps@mail.example>", "talent@bluefinanalytics.example",
				"Bluefin Analytics Talent", "Next steps with Bluefin Analytics", """
						Hi there,

						Thanks for your interest in Bluefin Analytics. We'd like to schedule a 30-minute call with \
						our engineering team. Could you share your availability for next week?

						Best,
						Riley
						Bluefin Analytics Talent Team""", false, InboundEmailState.PENDING_REVIEW,
				DetectedStatus.INTERVIEW, new BigDecimal("0.92"), "interview-invite", "Bluefin Analytics", null, null,
				new int[] { 4, 5 }, "Matches more than one application", 1, LocalTime.of(15, 40)),
				new SeedEmail("<demo-fernway-confirmation@mail.example>", "no-reply@hire.fernwayrobotics.example",
						"Fernway Robotics Hiring Team", "Thank you for applying to Fernway Robotics", """
								Hi there,

								Thank you for applying for the Cloud Engineer position at Fernway Robotics. Our team \
								will review your application and reach out if your background is a match.

								Due to the volume of applications, we unfortunately can't reply to every applicant \
								individually.

								Fernway Robotics Hiring Team""", false, InboundEmailState.PENDING_REVIEW,
						DetectedStatus.APPLIED, new BigDecimal("0.85"), "applied-confirm+reject-signal",
						"Fernway Robotics", "Cloud Engineer", 23, new int[0], "Not sure what this email means", 3,
						LocalTime.of(17, 5)),
				new SeedEmail("<demo-harborlight-alert@mail.example>", "jobs@harborlighthealth.example",
						"Harborlight Health Careers", "New roles at Harborlight Health", """
								Hi there,

								New jobs that match your saved search are open at Harborlight Health: Platform \
								Engineer (Remote) and Data Engineer (Chicago, IL). Apply now on our careers site.

								You can unsubscribe at any time.""", true, InboundEmailState.IGNORED,
						DetectedStatus.IGNORE, new BigDecimal("0.92"), "ignore-job-posting", null, null, null,
						new int[0], "Not a status update", 2, LocalTime.of(8, 30)));
	}

	/** A fictional email and the outcome the pipeline would have recorded for it. */
	private record SeedEmail(String messageId, String fromAddress, String fromName, String subject, String body,
			boolean bulk, InboundEmailState state, DetectedStatus detected, BigDecimal confidence, String rule,
			String company, String title, Integer appIndex, int[] candidateIndexes, String note, int daysAgo,
			LocalTime time) {
	}

	private record SeedApplication(String company, String title, String location, FoundVia foundVia, String resume,
			Integer salaryMin, Integer salaryMax, String notes, ApplicationStatus initialStatus, int daysAgo,
			List<Step> steps) {

		/** A fictional, per-user-unique posting URL on the reserved example.com domain. */
		String jobUrl() {
			String slug = (company + "-" + title).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
			return "https://jobs.example.com/" + slug;
		}

	}

}

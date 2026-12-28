package dev.parkerlemery.tracker.ingest;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.FoundVia;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.applications.StatusChangeView;
import dev.parkerlemery.tracker.support.TestUsers;

/** The decision table of {@link EmailProcessor}, one test per row, against the fixture corpus. */
@IntegrationTest
class EmailProcessorTest {

	/** Before every fixture's Date header, so tracked applications are older than the emails. */
	private static final Instant TRACKED_AT = Instant.parse("2026-11-01T12:00:00Z");

	@Autowired
	EmailProcessor processor;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	SenderRuleRepository senderRules;

	@Autowired
	Clock clock;

	@Test
	void row1IgnoredEmailIsLinkedNotQueued() {
		long u = user();
		long app = track(u, "Fernway", "Java Developer", APPLIED);
		long email = store(u, "linkedin-application-viewed.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);

		InboundEmail e = reload(u, email);
		assertThat(e.getState()).isEqualTo(InboundEmailState.IGNORED);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Not a status update");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(e.getProcessedAt()).isNotNull();
		assertThat(status(u, app)).isEqualTo(APPLIED);
	}

	@Test
	void row2UnsureEmailGoesToReviewAndIsLinked() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		// A confirmation holding a real rejection phrase: APPLIED at 0.85. (Ruling M2-R24: greenhouse-confirmation.eml's
		// conditional boilerplate no longer does; see boilerplateConfirmationIsLinkedNotHeld.)
		long email = store(u, "confirmation-real-rejection-phrase.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Not sure what this email means");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.APPLIED);
		assertThat(e.getConfidence()).isEqualByComparingTo(new BigDecimal("0.85"));
		assertThat(e.getRule()).isEqualTo("applied-confirm+reject-signal");
		assertThat(e.getExtractedCompany()).isEqualTo("Lumora");
		assertThat(e.getExtractedTitle()).isEqualTo("Backend Engineer");
		assertThat(e.getProcessedAt()).isNotNull();
		assertThat(appCount(u)).isEqualTo(1);
	}

	@Test
	void row3AlreadyAtTargetIsLinked() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", APPLIED);
		long email = store(u, "lever-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.LINKED);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Already Applied");
		assertThat(historySize(u, app)).isEqualTo(1);
	}

	@Test
	void row4ConfirmationForAnApplicationThatMovedOnIsLinked() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", INTERVIEW);
		long email = store(u, "lever-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.LINKED);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Confirmation for an application that has moved on");
		assertThat(status(u, app)).isEqualTo(INTERVIEW);
		assertThat(historySize(u, app)).isEqualTo(1);
	}

	/** Ruling M2-R18: an older email that would change the status goes to review, linked, with the note. */
	@Test
	void row5EmailOlderThanTheLatestChangeGoesToReview() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", APPLIED);
		// Moved to OA after the rejection email was sent (Dec 4).
		statuses.changeStatus(u, app, OA, Instant.parse("2026-12-05T08:00:00Z"), null);
		long email = store(u, "lever-rejection.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Older than the application's latest change");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(status(u, app)).isEqualTo(OA);
		assertThat(historySize(u, app)).isEqualTo(2);
	}

	@Test
	void row5OldRejectionAfterALaterChangeGoesToReview() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", APPLIED);
		statuses.changeStatus(u, app, INTERVIEW, Instant.parse("2026-12-01T09:00:00Z"), null);
		EmailMessage rejection = EmailFixtures.load("lever-rejection.eml");
		long email = store(u, new EmailMessage("<old-rejection@hire.lever.co>", rejection.fromAddress(),
				rejection.fromName(), rejection.subject(), Instant.parse("2026-11-15T10:00:00Z"), rejection.bodyText(),
				rejection.bulk()));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Older than the application's latest change");
		assertThat(status(u, app)).isEqualTo(INTERVIEW);
		assertThat(historySize(u, app)).isEqualTo(2);
	}

	/** Row 5 keeps LINKED only for an old confirmation (target APPLIED). */
	@Test
	void row5OldConfirmationIsStillLinked() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", SAVED);
		EmailMessage confirmation = EmailFixtures.load("lever-confirmation.eml");
		long email = store(u, new EmailMessage("<old-confirmation@hire.lever.co>", confirmation.fromAddress(),
				confirmation.fromName(), confirmation.subject(), Instant.parse("2026-10-15T10:00:00Z"),
				confirmation.bodyText(), confirmation.bulk()));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.LINKED);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Older than the application's latest change");
		assertThat(status(u, app)).isEqualTo(SAVED);
	}

	/** Gmail labels whole threads, so the owner's own replies land in the folder: never employer mail. */
	@Test
	void mailTheOwnerSentIsIgnored() {
		var owner = testUsers.create();
		long u = owner.id();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = store(u, new EmailMessage("<reply-1@mail.gmail.com>", " " + owner.email().toUpperCase() + " ",
				"Parker", "Re: Backend Engineer at Lumora", Instant.parse("2026-12-02T10:00:00Z"),
				"Thanks! I'd love to schedule a call on Tuesday afternoon.", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Sent by you");
		assertThat(e.getSubject()).isEqualTo("Re: Backend Engineer at Lumora");
		assertThat(e.getProcessedAt()).isNotNull();
		assertThat(status(u, app)).isEqualTo(APPLIED);
		assertThat(historySize(u, app)).isEqualTo(1);
	}

	@Test
	void sentByOwnerComparesTrimmedAndCaseInsensitive() {
		assertThat(EmailProcessor.sentByOwner(" Me@Gmail.com ", List.of("me@gmail.com"))).isTrue();
		assertThat(EmailProcessor.sentByOwner("me@gmail.com", java.util.Arrays.asList(null, "", " ME@gmail.com")))
			.isTrue();
		assertThat(EmailProcessor.sentByOwner("jobs@lumora.example", List.of("me@gmail.com"))).isFalse();
		assertThat(EmailProcessor.sentByOwner(null, List.of("me@gmail.com"))).isFalse();
	}

	@Test
	void row6AllowedTransitionIsAppliedAutomatically() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", APPLIED);
		long email = store(u, "lever-rejection.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Moved to Rejected");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(status(u, app)).isEqualTo(REJECTED);
		StatusChangeView change = statuses.history(u, app).getLast();
		assertThat(change.newStatus()).isEqualTo(REJECTED);
		assertThat(change.changedBy()).isEqualTo(ChangedBy.EMAIL);
		assertThat(change.occurredAt()).isEqualTo(Instant.parse("2026-12-04T20:09:41Z"));
		assertThat(change.inboundEmailId()).isEqualTo(email);
	}

	@Test
	void row7DisallowedTransitionGoesToReview() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", REJECTED);
		long email = store(u, "hackerrank-invite.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isEqualTo(app);
		assertThat(e.getNote()).isEqualTo("Can't move from Rejected to OA automatically");
		assertThat(status(u, app)).isEqualTo(REJECTED);
		assertThat(historySize(u, app)).isEqualTo(1);
	}

	@Test
	void row8AmbiguousMatchGoesToReviewWithCandidates() {
		long u = user();
		long backend = track(u, "Quillstack", "Backend Engineer", APPLIED);
		long frontend = track(u, "Quillstack", "Frontend Engineer", APPLIED);
		long email = store(u, "recruiter-schedule-interview.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isNull();
		assertThat(e.getCandidateIds()).containsExactlyInAnyOrder(backend, frontend);
		assertThat(e.getNote()).isEqualTo("Matches more than one application");
		assertThat(status(u, backend)).isEqualTo(APPLIED);
		assertThat(status(u, frontend)).isEqualTo(APPLIED);
	}

	@Test
	void row9ConfirmationForAnUntrackedJobCreatesAnApplication() {
		long u = user();
		long email = store(u, "linkedin-easy-apply-sent.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Created application");
		assertThat(e.getApplicationId()).isNotNull();
		ApplicationDetails d = applications.get(u, e.getApplicationId());
		assertThat(d.companyName()).isEqualTo("Fernway");
		assertThat(d.title()).isEqualTo("Java Developer");
		assertThat(d.status()).isEqualTo(APPLIED);
		assertThat(d.foundVia()).isEqualTo(FoundVia.LINKEDIN);
		assertThat(e.getExtractedCompany()).isEqualTo("Fernway");
		assertThat(e.getExtractedTitle()).isEqualTo("Java Developer");
	}

	@Test
	void row10UnknownCompanyGoesToReview() {
		long u = user();
		track(u, "Lumora", "Backend Engineer", APPLIED);
		// Ruling M2-R22: an interview invite naming company and title now creates its application (see
		// interviewInviteForAnUntrackedJobCreatesTheApplicationAtInterview); one naming no company still goes to review.
		long email = store(u, new EmailMessage("<row10@quillstack.com>", "maya.chen@quillstack.com", "Maya Chen",
				"Next steps", Instant.parse("2026-12-04T17:45:00Z"),
				"Hi Parker,\n\nThe team enjoyed reviewing your background, and we'd love to schedule a 45-minute video "
						+ "interview with our engineering manager about the role. Could you share your availability for next week?",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isNull();
		assertThat(e.getCandidateIds()).isNull();
		assertThat(e.getNote()).isEqualTo("No matching application");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(appCount(u)).isEqualTo(1);
	}

	@Test
	void createdApplicationHasEmailCreationRowDatedBySentAt() {
		long u = user();
		long email = store(u, "linkedin-easy-apply-sent.eml");

		processor.process(email);

		long app = reload(u, email).getApplicationId();
		Instant sent = Instant.parse("2026-12-01T02:11:09Z");
		assertThat(applications.get(u, app).appliedAt()).isEqualTo(sent);
		assertThat(statuses.history(u, app)).singleElement().satisfies(h -> {
			assertThat(h.oldStatus()).isNull();
			assertThat(h.newStatus()).isEqualTo(APPLIED);
			assertThat(h.changedBy()).isEqualTo(ChangedBy.EMAIL);
			assertThat(h.inboundEmailId()).isEqualTo(email);
			assertThat(h.occurredAt()).isEqualTo(sent);
		});
	}

	@Test
	void secondConfirmationForSameJobLinksInsteadOfDuplicating() {
		long u = user();
		// The LinkedIn confirmation, rewritten for the job the Greenhouse fixture confirms.
		EmailMessage linkedin = rewrite(EmailFixtures.load("linkedin-easy-apply-sent.eml"), "<li-lumora@mail>");
		long first = store(u, linkedin);
		long second = store(u, "greenhouse-confirmation-interview-boilerplate.eml");

		assertThat(processor.process(first)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(processor.process(second)).isEqualTo(InboundEmailState.LINKED);

		assertThat(appCount(u)).isEqualTo(1);
		long app = reload(u, first).getApplicationId();
		assertThat(reload(u, second).getApplicationId()).isEqualTo(app);
		assertThat(reload(u, second).getNote()).isEqualTo("Already Applied");
		assertThat(applications.get(u, app).title()).isEqualTo("Platform Engineer");
	}

	@Test
	void secondRoleAtSameCompanyCreatesSecondApplication() {
		long u = user();
		long backend = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = store(u, "greenhouse-confirmation-interview-boilerplate.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		long platform = reload(u, email).getApplicationId();
		assertThat(platform).isNotEqualTo(backend);
		assertThat(appCount(u)).isEqualTo(2);
		ApplicationDetails d = applications.get(u, platform);
		assertThat(d.title()).isEqualTo("Platform Engineer");
		assertThat(d.companyId()).isEqualTo(applications.get(u, backend).companyId());
		assertThat(d.foundVia()).isNull();
	}

	@Test
	void nonJobApplicationReceivedGoesToReviewNotCreated() {
		long u = user();
		long email = store(u, "apartment-application-received.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("May not be about a job");
		assertThat(e.getApplicationId()).isNull();
		assertThat(appCount(u)).isZero();
	}

	@Test
	void icimsConfirmationCreatesAnApplicationFromTheDisplayName() {
		long u = user();
		long email = store(u, "icims-position-of-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Northwind Traders, Inc");
		assertThat(d.title()).isEqualTo("Intern, IT Platforms");
		assertThat(d.status()).isEqualTo(APPLIED);
	}

	/**
	 * Ruling M2-R21 (supersedes the round-1 "goes to review"): a confirmation naming the company but no job title
	 * creates its application with the fixed placeholder title.
	 */
	@Test
	void confirmationWithCompanyButNoTitleCreatesAPlaceholderApplication() {
		long u = user();
		long email = store(u, new EmailMessage("<no-title@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io",
				null, "Thank you for applying to Contoso", Instant.parse("2026-12-02T10:00:00Z"),
				"Thanks for applying to Contoso. Your application has been received and we will review it soon.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Created application");
		assertThat(e.getExtractedCompany()).isEqualTo("Contoso");
		assertThat(e.getExtractedTitle()).isNull();
		assertThat(appCount(u)).isEqualTo(1);
		assertThat(applications.get(u, e.getApplicationId()).title()).isEqualTo("Role not stated in email");
	}

	@Test
	void recruiterFromCompanyAddressCreatesApplication() {
		long u = user();
		long email = store(u, "recruiter-direct-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Fernway");
		assertThat(d.title()).isEqualTo("Java Developer");
		assertThat(d.status()).isEqualTo(APPLIED);
		assertThat(d.foundVia()).isNull();
	}

	@Test
	void jobPostingAlertNeverCreatesOrMovesAnApplication() {
		long untracked = user();
		long email = store(untracked, "company-new-position-alert.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(appCount(untracked)).isZero();

		long tracked = user();
		long saved = track(tracked, "Lumora", "Backend Engineer", SAVED);
		long alert = store(tracked, "company-new-position-alert.eml");

		assertThat(processor.process(alert)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(appCount(tracked)).isEqualTo(1);
		assertThat(status(tracked, saved)).isEqualTo(SAVED);
		assertThat(historySize(tracked, saved)).isEqualTo(1);
	}

	@Test
	void processingANonReceivedEmailDoesNothing() {
		long u = user();
		long email = store(u, "linkedin-easy-apply-sent.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		InboundEmail first = reload(u, email);
		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		assertThat(appCount(u)).isEqualTo(1);
		assertThat(historySize(u, first.getApplicationId())).isEqualTo(1);
		assertThat(reload(u, email).getVersion()).isEqualTo(first.getVersion());
	}

	@Test
	void otherUsersApplicationsAreNeverCandidates() {
		long other = user();
		long theirs = track(other, "Fernway", "Java Developer", APPLIED);
		long u = user();
		long email = store(u, "linkedin-easy-apply-sent.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		long mine = reload(u, email).getApplicationId();
		assertThat(mine).isNotEqualTo(theirs);
		assertThat(appCount(u)).isEqualTo(1);
		assertThat(historySize(other, theirs)).isEqualTo(1);

		// An ambiguous match never offers another user's applications either. (Ruling M2-R22: the interview for an
		// untracked job now creates the user's own application rather than going to review.)
		track(other, "Quillstack", "Backend Engineer", APPLIED);
		track(other, "Quillstack", "Frontend Engineer", APPLIED);
		long interview = store(u, "recruiter-schedule-interview.eml");
		assertThat(processor.process(interview)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(reload(u, interview).getNote()).isEqualTo("Created application");
		assertThat(reload(u, interview).getCandidateIds()).isNull();
		assertThat(applications.get(u, reload(u, interview).getApplicationId()).status()).isEqualTo(INTERVIEW);
		assertThat(appCount(u)).isEqualTo(2);
	}

	@Test
	void indeedSenderIsRecordedAsFoundViaIndeed() {
		long u = user();
		long email = store(u, new EmailMessage("<indeed-apply@mail>", "indeedapply@indeedemail.com", "Indeed Apply",
				"Indeed Application: Backend Engineer", Instant.parse("2026-12-02T10:00:00Z"),
				"Your application has been submitted. Thank you for applying for the Backend Engineer position at Orbitly."));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Orbitly");
		assertThat(d.foundVia()).isEqualTo(FoundVia.INDEED);
	}

	@Test
	void markFailedSendsTheEmailToReview() {
		long u = user();
		long email = store(u, "linkedin-easy-apply-sent.eml");

		processor.markFailed(email, "boom");

		InboundEmail e = reload(u, email);
		assertThat(e.getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(e.getNote()).isEqualTo("Couldn't process automatically: boom");
		assertThat(e.getProcessedAt()).isNotNull();
		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(appCount(u)).isZero();
	}

	@Test
	void ignoredSenderAlertIsIgnoredNotQueued() {
		long u = user();
		ignore(u, "news@acme.example", "Acme Updates");
		long email = store(u, unknown("<ign-1@mail>", "News@Acme.example", "Acme Updates"));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Ignored: you asked to ignore this sender");
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.UNKNOWN);
		assertThat(e.getProcessedAt()).isNotNull();
	}

	@Test
	void ignoredSenderNeverOverridesConfidentStatus() {
		long u = user();
		long app = track(u, "Brightpath Labs", "Software Engineer, New Grad", APPLIED);
		EmailMessage rejection = EmailFixtures.load("lever-rejection.eml");
		ignore(u, rejection.fromAddress(), rejection.fromName());
		long email = store(u, rejection);

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(status(u, app)).isEqualTo(REJECTED);
	}

	@Test
	void ignoredSenderNeverHidesARejectionSignal() {
		long u = user();
		track(u, "Lumora", "Backend Engineer", APPLIED);
		// APPLIED capped at 0.85 by the rejection safety net: it still goes to review, not ignored.
		EmailMessage confirmation = EmailFixtures.load("confirmation-real-rejection-phrase.eml");
		ignore(u, confirmation.fromAddress(), confirmation.fromName());
		long email = store(u, confirmation);

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reload(u, email).getRule()).endsWith("+reject-signal");
	}

	@Test
	void ignoredSenderNeverHidesUnknownRejectionWording() {
		long u = user();
		ignore(u, "careers@lumora.example", "Lumora Careers");
		// No reject rule fires (UNKNOWN), but the wording is a rejection: it must reach review.
		long email = store(u, new EmailMessage("<unknown-reject@mail>", "careers@lumora.example", "Lumora Careers",
				"Update", Instant.parse("2026-12-02T10:00:00Z"),
				"Unfortunately, the role was filled before we could reach you.", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reload(u, email).getDetectedStatus()).isEqualTo(DetectedStatus.UNKNOWN);
	}

	@Test
	void sharedAtsAddressIsDistinguishedByDisplayName() {
		long u = user();
		String ats = "no-reply@us.greenhouse-mail.io";
		ignore(u, ats, "Lumora Hiring Team");
		long lumora = store(u, unknown("<ats-lumora@mail>", ats, "Lumora Hiring Team"));
		long fernway = store(u, unknown("<ats-fernway@mail>", ats, "Fernway Hiring Team"));

		assertThat(processor.process(lumora)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(processor.process(fernway)).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void trustedSenderLetsRecruiterConfirmationCreateApplication() {
		// A confirmation from a plain company address with one job word ("recruiter"): job evidence 1 on its own.
		long untrusted = user();
		long before = store(untrusted, weakConfirmation("<weak-1@mail>"));
		assertThat(processor.process(before)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reload(untrusted, before).getNote()).isEqualTo("May not be about a job");

		long u = user();
		senderRules.upsert(u, "jane.doe@fernway.com", "Jane Doe", SenderRuleAction.TRUST, clock.instant());
		long email = store(u, weakConfirmation("<weak-2@mail>"));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Fernway");
		assertThat(d.title()).isEqualTo("Java Developer");
	}

	@Test
	void trustedSenderNeverLowersTheThreshold() {
		long u = user();
		track(u, "Lumora", "Backend Engineer", APPLIED);
		EmailMessage confirmation = EmailFixtures.load("confirmation-real-rejection-phrase.eml");
		senderRules.upsert(u, confirmation.fromAddress(), confirmation.fromName(), SenderRuleAction.TRUST,
				clock.instant());
		long email = store(u, confirmation);

		// APPLIED at 0.85 (rejection safety net) stays below 0.9 for a trusted sender too.
		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reload(u, email).getNote()).isEqualTo("Not sure what this email means");
	}

	/** A hostile 10 KB Message-ID (incompressible) still stores through the unique index and processes. */
	@Test
	void hugeMessageIdIsStoredAndProcessed() {
		long u = user();
		StringBuilder id = new StringBuilder("<");
		while (id.length() < 10_000) {
			id.append(java.util.UUID.randomUUID().toString().replace("-", ""));
		}
		id.append("@hostile.example>");
		String eml = ("From: Someone <someone@hostile.example>\r\nSubject: Weekend plans\r\n"
				+ "Date: Wed, 02 Dec 2026 10:00:00 +0000\r\nMessage-ID: " + id + "\r\nContent-Type: text/plain\r\n\r\n"
				+ "Hi Parker, are you free on Saturday?\r\n");
		EmailMessage message = MimeMessages.parse(
				new java.io.ByteArrayInputStream(eml.getBytes(java.nio.charset.StandardCharsets.UTF_8)), clock.instant());
		long email = store(u, message);

		// Ruling M2-R23: unreadable mail with no job evidence is ignored.
		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(reload(u, email).getMessageId()).startsWith("<sha256-");
		// The same message again is deduplicated by the hashed id.
		assertThat(emails.insertIfAbsent(u, message, clock.instant())).isFalse();
	}

	// Tuning round 2.

	@Test
	void jobPostingNamingATrackedApplicationIsIgnoredButNotLinked() {
		long u = user();
		track(u, "Brightpath Labs", "Software Engineer", APPLIED);
		long email = store(u, "linkedin-company-is-hiring.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);
		assertThat(reload(u, email).getApplicationId()).isNull();
	}

	@Test
	void resumeSubmissionConfirmationCreatesAnApplication() {
		long u = user();
		long email = store(u, "workday-resume-submission.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Contoso Financial");
		assertThat(d.title()).isEqualTo("Summer 2027 Technology Intern");
	}

	@Test
	void rejectionWithTalentCommunityFooterRejectsTheTrackedApplication() {
		long u = user();
		long app = track(u, "Contoso", "AI Development Intern - Information Services (Summer 2027)", APPLIED);
		long email = store(u, "rejection-closer-match-talent-community.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(status(u, app)).isEqualTo(REJECTED);
	}

	// Ruling M2-R24.

	@Test
	void boilerplateConfirmationIsLinkedNotHeld() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = store(u, "greenhouse-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.LINKED);
		assertThat(reload(u, email).getApplicationId()).isEqualTo(app);
		assertThat(reload(u, email).getRule()).isEqualTo("applied-confirm");
	}

	@Test
	void boilerplateConfirmationForAnUntrackedJobCreatesTheApplication() {
		long u = user();
		long email = store(u, "greenhouse-confirmation.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		ApplicationDetails d = applications.get(u, reload(u, email).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Lumora");
		assertThat(d.title()).isEqualTo("Backend Engineer");
	}

	// Tuning round 2, addendum: rulings M2-R21, M2-R22, M2-R23.

	@Test
	void companyOnlyConfirmationCreatesAPlaceholderApplicationThenLinksTheNext() {
		long u = user();
		long first = store(u, companyOnlyConfirmation("<r21-a@greenhouse-mail.io>"));

		assertThat(processor.process(first)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		ApplicationDetails d = applications.get(u, reload(u, first).getApplicationId());
		assertThat(d.companyName()).isEqualTo("Contoso");
		assertThat(d.title()).isEqualTo("Role not stated in email");
		assertThat(d.status()).isEqualTo(APPLIED);

		long second = store(u, companyOnlyConfirmation("<r21-b@greenhouse-mail.io>"));
		assertThat(processor.process(second)).isEqualTo(InboundEmailState.LINKED);
		assertThat(reload(u, second).getApplicationId()).isEqualTo(d.id());
		assertThat(appCount(u)).isEqualTo(1);
	}

	@Test
	void laterTitledEmailFillsInThePlaceholderTitle() {
		long u = user();
		long app = track(u, "Contoso", "Role not stated in email", APPLIED);
		long email = store(u, new EmailMessage("<r21-fill@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io",
				"Contoso Hiring Team", "Interview Invitation", Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam,\n\nThank you for applying to the Data Analyst Intern role at Contoso. We would like to schedule a "
						+ "video interview with you.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		assertThat(reload(u, email).getApplicationId()).isEqualTo(app);
		ApplicationDetails d = applications.get(u, app);
		assertThat(d.title()).isEqualTo("Data Analyst Intern");
		assertThat(d.status()).isEqualTo(INTERVIEW);
	}

	@Test
	void placeholderTitleIsNotFilledWhenTheCompanyHasAnotherApplication() {
		long u = user();
		long placeholder = track(u, "Contoso", "Role not stated in email", APPLIED);
		track(u, "Contoso", "Backend Engineer", APPLIED);
		long email = store(u, new EmailMessage("<r21-nofill@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io",
				"Contoso Hiring Team", "Thank you for applying", Instant.parse("2026-12-02T10:00:00Z"),
				"Thank you for applying to the Data Analyst Intern role at Contoso.", false));

		processor.process(email);

		assertThat(applications.get(u, placeholder).title()).isEqualTo("Role not stated in email");
	}

	@Test
	void interviewInviteForAnUntrackedJobCreatesTheApplicationAtInterview() {
		long u = user();
		long email = store(u, new EmailMessage("<r22@contoso.com>", "alex@contoso.com", "Alex Kim",
				"Interview Invitation for Summer 2027 Internship Program – Software Engineering Intern",
				Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam,\n\nWe enjoyed your application and would like to move you forward for the Summer 2027 "
						+ "Internship Program – Software Engineering Intern role at Contoso. Please share your availability.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Created application");
		ApplicationDetails d = applications.get(u, e.getApplicationId());
		assertThat(d.companyName()).isEqualTo("Contoso");
		assertThat(d.title()).isEqualTo("Summer 2027 Internship Program – Software Engineering Intern");
		assertThat(d.status()).isEqualTo(INTERVIEW);
	}

	@Test
	void rejectionForAnUntrackedJobStillGoesToReview() {
		long u = user();
		long email = store(u, "lever-offer-to-another-candidate.eml");

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reload(u, email).getNote()).isEqualTo("No matching application");
		assertThat(appCount(u)).isZero();
	}

	@Test
	void unknownEmailWithNoJobEvidenceIsIgnored() {
		long u = user();
		long email = store(u, new EmailMessage("<r23@google.com>", "drive-shares-dm-noreply@google.com", "Pat (via Google Sheets)",
				"Spreadsheet shared with you: \"Budget 2027\"", Instant.parse("2026-12-02T10:00:00Z"),
				"Pat has invited you to edit the following spreadsheet: Budget 2027. Open in Sheets.", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.IGNORED);
		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Not about a job");
		assertThat(e.getApplicationId()).isNull();
	}

	@Test
	void unknownEmailWithRejectionWordingIsNeverIgnoredForLackOfJobEvidence() {
		long u = user();
		long email = store(u, new EmailMessage("<r23-reject@contoso.example>", "pat@contoso.example", null, "Update",
				Instant.parse("2026-12-02T10:00:00Z"), "Unfortunately, the team chose someone else.", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void unknownEmailWithJobEvidenceStillGoesToReview() {
		long u = user();
		long email = store(u, new EmailMessage("<r23-job@contoso.example>", "pat@contoso.example", null,
				"Quick question", Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam, I'm a recruiter at Contoso and saw your resume. Do you have a minute?", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	private static EmailMessage companyOnlyConfirmation(String messageId) {
		return new EmailMessage(messageId, "no-reply@us.greenhouse-mail.io", null, "Thank you for applying to Contoso",
				Instant.parse("2026-12-02T10:00:00Z"),
				"Thanks for applying to Contoso. Your application has been received and we will review it soon.", false);
	}

	// Tuning round 2, review fix round.

	@Test
	void unreadableMailFromATrackedEmployerIsNeverIgnored() {
		for (String body : List.of("Hi Sam, thanks for chatting. We decided to go another way, but best of luck.",
				"Sadly we won't be extending an offer.", "We'd like to bring you onsite next week.",
				"Congratulations! Attached are the compensation details and start date.", "Can you do Thursday at 2?")) {
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", APPLIED);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@contoso.com>",
					"jordan@contoso.com", "Jordan Lee", "Hi", Instant.parse("2026-12-02T10:00:00Z"), body, false));

			assertThat(processor.process(email)).as(body).isEqualTo(InboundEmailState.PENDING_REVIEW);
			assertThat(reload(u, email).getApplicationId()).as(body).isEqualTo(app);
		}
	}

	@Test
	void outreachEventsAndPrepNeverCreateAnApplication() {
		List<EmailMessage> mails = List.of(
				new EmailMessage("<r6-a@contoso.com>", "talent@contoso.com", "Contoso Talent",
						"Interested in a Data Engineer role at Contoso?", Instant.parse("2026-12-02T10:00:00Z"),
						"Hi Sam, We'd love to schedule a call about the Data Engineer Intern position at Contoso. Would you "
								+ "be interested in interviewing?",
						false),
				new EmailMessage("<r6-b@contoso.com>", "careers@contoso.com", "Contoso Careers",
						"Contoso Virtual Career Fair: Interview tips", Instant.parse("2026-12-02T10:00:00Z"),
						"Hi Sam, We would like to invite you to our interview workshop for interns at Contoso next week.",
						false),
				new EmailMessage("<r6-c@contoso.com>", "careers@contoso.com", "Contoso Careers",
						"Technical Interview with Contoso - Software Engineer Intern prep",
						Instant.parse("2026-12-02T10:00:00Z"),
						"Practice for the Software Engineer Intern role with an online assessment before the day.", false));
		for (EmailMessage mail : mails) {
			long u = user();
			processor.process(store(u, mail));

			assertThat(appCount(u)).as(mail.subject()).isZero();
		}
	}

	@Test
	void interviewNamingOnlyTheCompanyDoesNotCreateAPlaceholder() {
		long u = user();
		long email = store(u, new EmailMessage("<r22-amended@contoso.com>", "alex@contoso.com", "Alex Kim",
				"Interview invitation", Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam, thank you for applying to Contoso. We would like to schedule a video interview about the role.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(appCount(u)).isZero();
	}

	@Test
	void talentCommunityAndVolunteerApplicationsNeverCreate() {
		List<EmailMessage> mails = List.of(
				new EmailMessage("<r8-a@icims.com>", "noreply@icims.com", "Contoso Talent Community",
						"Thank you for your application", Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your application to Contoso Talent Community. Our recruiting team will reach out "
								+ "about relevant positions.",
						false),
				new EmailMessage("<r8-b@contoso.com>", "noreply@contoso.com", null,
						"Contoso Volunteer Application Received", Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your application. Our hiring team will review your application.", false));
		for (EmailMessage mail : mails) {
			long u = user();
			processor.process(store(u, mail));

			assertThat(appCount(u)).as(mail.subject()).isZero();
		}
	}

	@Test
	void placeholderTitleIsNotFilledByAnEmailThatGoesToReview() {
		long u = user();
		long app = track(u, "Contoso", "Role not stated in email", APPLIED);
		statuses.changeStatus(u, app, OA, Instant.parse("2026-12-05T08:00:00Z"), null);
		// Sent before the move to OA: an old interview email goes to review.
		long email = store(u, new EmailMessage("<r10@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io",
				"Contoso Hiring Team", "Interview Invitation", Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam,\n\nThank you for applying to the Data Analyst Intern role at Contoso. We would like to schedule a "
						+ "video interview with you.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(applications.get(u, app).title()).isEqualTo("Role not stated in email");
	}

	// Follow-up: thread replies, a second requisition, "close second".

	private static final String TEAMS_INVITE = """
			________________________________________________________________________________
			Microsoft Teams meeting
			Join on your computer, mobile app or room device
			Join: https://teams.microsoft.com/l/meetup-join/19%3ameeting_abc
			Meeting ID: 123 456 789 012
			Passcode: a1b2c3
			________________________________________________________________________________
			""";

	/** Fix round ruling: logistics from the matched employer's own address is linked; nothing else is. */
	@Test
	void logisticsReplyFromATrackedEmployerIsLinkedWithoutAStatusChange() {
		List<String[]> mails = List.of(
				new String[] { "Re: Data Analyst", "Hello Thanks for reaching out, I will reach out to you on 23rd\n\n"
						+ "From: Sam Lee <sam@example.com>\nSent: Monday, December 1, 2026 9:00 AM\nTo: Jordan Lee\n"
						+ "Subject: Data Analyst\n\nHi Jordan, I wanted to follow up on the Data Analyst role and share a "
						+ "few times that would suit me next week, any afternoon from Tuesday through Friday, or a short "
						+ "call on Monday morning if that is easier for the team. Thanks again for your time, and I look "
						+ "forward to hearing from you about the role and the team.\n\nOn Fri, Nov 28, 2026 at 9:00 AM "
						+ "Jordan Lee <jordan@contoso.com> wrote:\n> Hi Sam, great to meet you." },
				new String[] { "Re: Interview", "Its Microsoft Teams -- Shivali" },
				new String[] { "Automatic reply: Data Analyst", "I am currently out of the office with limited access "
						+ "to email and will respond when I return." },
				new String[] { "Re: Data Analyst", "Thank You! I'll share the interview invite shortly." },
				new String[] { "Sam Lee / Jordan Lee", TEAMS_INVITE },
				new String[] { "Re: Today", "Hi Sam - I can connect at 3pm if that works for you today. Hope all is "
						+ "well, safe travels." },
				new String[] { "Re: Monday", "All good Sam - @Pat can you reschedule to 9am on Monday." });
		for (String[] mail : mails) {
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", INTERVIEW);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@contoso.com>",
					"jordan@contoso.com", "Jordan Lee", mail[0], Instant.parse("2026-12-02T10:00:00Z"), mail[1], false));

			assertThat(processor.process(email)).as(mail[1]).isEqualTo(InboundEmailState.LINKED);
			InboundEmail e = reload(u, email);
			assertThat(e.getApplicationId()).as(mail[1]).isEqualTo(app);
			assertThat(e.getNote()).as(mail[1]).isEqualTo("Added to the application's emails");
			assertThat(status(u, app)).as(mail[1]).isEqualTo(INTERVIEW);
			assertThat(historySize(u, app)).as(mail[1]).isEqualTo(1);
		}
	}

	@Test
	void anythingButLogisticsFromATrackedEmployerIsNeverLinkedSilently() {
		List<Object[]> mails = List.of(
				new Object[] { "We're offering you the Data Analyst role!", INTERVIEW },
				new Object[] { "Welcome aboard! Your first day is January 5", INTERVIEW },
				new Object[] { "Can you do a technical interview Thursday?", APPLIED },
				new Object[] { "You've been selected for the next stage", APPLIED },
				new Object[] { "We're going in another direction.", INTERVIEW },
				new Object[] { "we've chosen to go with someone whose experience is a closer fit", INTERVIEW },
				new Object[] { "the team has decided to pause this role", INTERVIEW },
				new Object[] { "This position is no longer available", INTERVIEW },
				new Object[] { "Great news, you passed the phone screen!", APPLIED },
				// An allowlisted phrase does not outweigh a veto.
				new Object[] { "Are you available Thursday for an interview?", APPLIED },
				new Object[] { "Sadly we won't be extending an offer.", INTERVIEW });
		for (Object[] mail : mails) {
			String body = (String) mail[0];
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", (ApplicationStatus) mail[1]);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@contoso.com>",
					"jordan@contoso.com", "Jordan Lee", "Hi", Instant.parse("2026-12-02T10:00:00Z"), body, false));

			assertThat(processor.process(email)).as(body).isNotEqualTo(InboundEmailState.LINKED);
			assertThat(reload(u, email).getApplicationId()).as(body).isEqualTo(app);
		}
	}

	@Test
	void logisticsMatchedOnlyByFreeTextOrSentInBulkIsNotLinked() {
		long u = user();
		track(u, "Contoso", "Data Analyst", INTERVIEW);
		long friend = store(u, new EmailMessage("<friend@mail.gmail.com>", "alex@gmail.com", "Alex", "Hey",
				Instant.parse("2026-12-02T10:00:00Z"), "how did the Contoso thing go?", false));
		long bulk = store(u, new EmailMessage("<bulk@contoso.com>", "jordan@contoso.com", "Jordan Lee", "Re: Today",
				Instant.parse("2026-12-02T10:00:00Z"), "Thanks for reaching out, I will reach out to you soon.", true));

		assertThat(processor.process(friend)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(processor.process(bulk)).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	/** Live: a Teams invite whose subject names another role sat in review with its one candidate. */
	@Test
	void logisticsWithASingleCandidateIsLinked() {
		long u = user();
		long app = track(u, "Contoso", "Data Analyst", INTERVIEW);
		long email = store(u, new EmailMessage("<teams@contoso.com>", "recruiter@contoso.com", "Contoso Recruiting",
				"Interview with Sam Lee- AI Intern", Instant.parse("2026-12-02T10:00:00Z"), TEAMS_INVITE, false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.LINKED);
		assertThat(reload(u, email).getApplicationId()).isEqualTo(app);
	}

	// Fix round 2.

	@Test
	void rejectionBoilerplateWithoutASecondPersonSubjectNeverRejects() {
		for (String body : List.of(
				"Thank you for applying to Contoso. We have received your application. Applications that will not be "
						+ "progressed are notified within 30 days.",
				"Thank you for applying to Contoso. Unsuccessful candidates who will not be progressed will be informed.",
				"Please note that we will not be progressing applications until January.",
				"Thank you for applying to Contoso. You are not among those selected to be contacted yet; we review in "
						+ "batches.",
				"Not among those selected? You'll hear from us either way.")) {
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", APPLIED);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@contoso.com>",
					"jordan@contoso.com", "Jordan Lee", "Your application", Instant.parse("2026-12-02T10:00:00Z"), body,
					false));

			processor.process(email);

			assertThat(reload(u, email).getDetectedStatus()).as(body).isNotEqualTo(DetectedStatus.REJECTED);
			assertThat(status(u, app)).as(body).isEqualTo(APPLIED);
		}
	}

	@Test
	void bulkRejectionWordingNeverCreatesARejectedApplication() {
		List<EmailMessage> mails = List.of(
				new EmailMessage("<n2-a@linkedin.com>", "jobs-noreply@linkedin.com", "LinkedIn Job Alerts",
						"Data Analyst at Contoso", Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your interest in the Data Analyst position at Contoso. We decided not to move "
								+ "forward with the old posting, so apply to the new one now!",
						true),
				new EmailMessage("<n2-b@contoso.com>", "careers@contoso.com", "Contoso Careers",
						"Contoso Careers Newsletter", Instant.parse("2026-12-02T10:00:00Z"),
						"Thanks for your interest in the Data Analyst position at Contoso. That role will not be "
								+ "progressing this year, but browse our other openings at Contoso.",
						true),
				new EmailMessage("<n2-c@joinhandshake.com>", "notifications@joinhandshake.com", "Handshake",
						"Contoso Fellowship update", Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your interest in the Data Analyst Fellow position at Contoso. Students who were "
								+ "not among those selected for the fall cohort can reapply.",
						true));
		for (EmailMessage mail : mails) {
			long u = user();
			processor.process(store(u, mail));

			assertThat(appCount(u)).as(mail.messageId()).isZero();
		}
	}

	@Test
	void rejectionOrOfferInsideALogisticsShapedReplyIsNeverLinked() {
		for (String body : List.of("Thanks for reaching out, the hiring team has decided to go with someone else.",
				"Thanks for reaching out, we hired someone else.",
				"Thanks for reaching out, we've moved forward with another person.",
				"Thanks for reaching out - the role was closed last week.",
				"Thanks for reaching out, we would love to have you aboard! I'll send the paperwork shortly.",
				"Can we reschedule your call with the VP to talk about your package?",
				"Thanks for reaching out — what's your availability for a call to discuss the verbal?")) {
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", INTERVIEW);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@contoso.com>",
					"jordan@contoso.com", "Jordan Lee", "Re: Data Analyst", Instant.parse("2026-12-02T10:00:00Z"), body,
					false));

			assertThat(processor.process(email)).as(body).isNotEqualTo(InboundEmailState.LINKED);
			assertThat(reload(u, email).getApplicationId()).as(body).isEqualTo(app);
		}
	}

	@Test
	void duplicateConfirmationWithPayOrBenefitsFooterStillLinks() {
		for (String footer : List.of("At Contoso we offer competitive benefits.",
				"The salary range for this role is $80k-$100k.",
				"Learn more about our total rewards package.")) {
			long u = user();
			long app = track(u, "Contoso", "Data Analyst", APPLIED);
			long email = store(u, new EmailMessage("<" + java.util.UUID.randomUUID() + "@greenhouse-mail.io>",
					"no-reply@us.greenhouse-mail.io", "Contoso Hiring Team", "Thank you for applying to Contoso",
					Instant.parse("2026-12-02T10:00:00Z"),
					"Thank you for applying to the Data Analyst position at Contoso. We have received your application. "
							+ footer,
					false));

			assertThat(processor.process(email)).as(footer).isEqualTo(InboundEmailState.LINKED);
			assertThat(reload(u, email).getApplicationId()).as(footer).isEqualTo(app);
		}
	}

	@Test
	void someoneElseFromTheTeamIsNotARejectionSignal() {
		long u = user();
		long email = store(u, new EmailMessage("<someone-else@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io",
				"Contoso Hiring Team", "Thank you from Contoso - Data Analyst application",
				Instant.parse("2026-12-02T10:00:00Z"),
				"Thank you for applying. Someone else from the team will reach out to schedule your phone screen.", false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);
		InboundEmail e = reload(u, email);
		assertThat(e.getRule()).doesNotEndWith("+reject-signal");
		assertThat(e.getNote()).isEqualTo("Created application");
		// The interview-invite rule (unchanged) reads "will reach out to schedule your phone screen" as a step.
		assertThat(applications.get(u, e.getApplicationId()).status()).isEqualTo(INTERVIEW);
	}

	@Test
	void requisitionIdsNeverReadAYearRangeAsAnId() {
		assertThat(EmailProcessor.requisitionIds("Summer 2026-2027 internship")).isEmpty();
		assertThat(EmailProcessor.requisitionIds("Req 2026-1234, R0003995")).containsExactly("2026-1234", "R0003995");
	}

	/** Ruling M2-R25. */
	@Test
	void confidentRejectionForAnUntrackedTitledJobCreatesItAtRejected() {
		List<EmailMessage> mails = List.of(
				new EmailMessage("<r25-a@myworkday.com>", "contoso@myworkday.com", "Contoso", "Update on your application",
						Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your time and interest in the 00018341 Intern/Co-op - Information Technology "
								+ "(Fall 2026) (Evergreen) (Open) at this time we are not moving forward with your "
								+ "application for this role.",
						false),
				new EmailMessage("<r25-b@greenhouse-mail.io>", "no-reply@us.greenhouse-mail.io", "Contoso Weigh",
						"Your application to Contoso Weigh", Instant.parse("2026-12-02T10:00:00Z"),
						"Thank you for your interest in the Software or Computer Engineer Intern - Summer 2027 position "
								+ "at Contoso Weigh. After careful review, we have decided to proceed with other "
								+ "applicants who more closely fit our needs.",
						false));
		for (EmailMessage mail : mails) {
			long u = user();
			long email = store(u, mail);

			assertThat(processor.process(email)).as(mail.messageId()).isEqualTo(InboundEmailState.AUTO_APPLIED);
			InboundEmail e = reload(u, email);
			assertThat(e.getNote()).isEqualTo("Created application");
			ApplicationDetails created = applications.get(u, e.getApplicationId());
			assertThat(created.status()).isEqualTo(REJECTED);
			assertThat(created.appliedAt()).isNull();
			assertThat(created.title()).isNotEqualTo(EmailMatcher.PLACEHOLDER_TITLE);
			List<StatusChangeView> history = statuses.history(u, created.id());
			assertThat(history).hasSize(1);
			assertThat(history.getFirst().oldStatus()).isNull();
			assertThat(history.getFirst().newStatus()).isEqualTo(REJECTED);
		}
	}

	@Test
	void companyOnlyRejectionForAnUntrackedJobStillGoesToReview() {
		long u = user();
		long email = store(u, new EmailMessage("<r25-c@contoso.com>", "careers@contoso.com", "Contoso Recruiting",
				"Your application to Contoso", Instant.parse("2026-12-02T10:00:00Z"),
				"Thank you for applying to Contoso. After careful review, we have decided to proceed with other "
						+ "applicants for this position.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(appCount(u)).isZero();
	}

	@Test
	void confirmationForADifferentRequisitionCreatesANewApplication() {
		long u = user();
		long old = track(u, "Contoso", "Software Engineer Intern (R0003986)", INTERVIEW);
		long email = store(u, requisitionConfirmation("<req-new@myworkday.com>", "Software Engineer Intern R0003995"));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getNote()).isEqualTo("Created application");
		assertThat(e.getApplicationId()).isNotEqualTo(old);
		ApplicationDetails created = applications.get(u, e.getApplicationId());
		assertThat(created.status()).isEqualTo(APPLIED);
		assertThat(created.title()).isEqualTo("Software Engineer Intern R0003995");
		assertThat(status(u, old)).isEqualTo(INTERVIEW);
		assertThat(appCount(u)).isEqualTo(2);
	}

	/** The old application's requisition is known only from a recruiter email linked to it. */
	@Test
	void confirmationForADifferentRequisitionThanALinkedEmailsCreatesANewApplication() {
		long u = user();
		long old = track(u, "Contoso", "Software Engineer Intern", INTERVIEW);
		long recruiter = store(u, new EmailMessage("<req-old@contoso.com>", "jordan@contoso.com", "Jordan Lee",
				"Next steps", Instant.parse("2026-11-20T10:00:00Z"),
				"I'm happy to move you forward for the R0003986 Software Engineer Intern opportunity.", false));
		jdbc.sql("UPDATE inbound_emails SET application_id = ? WHERE id = ?").params(old, recruiter).update();
		long email = store(u, new EmailMessage("<req-subject@myworkday.com>", "contoso@myworkday.com", "Contoso",
				"Thank You For Applying! (R0003995)", Instant.parse("2026-12-02T10:00:00Z"),
				"Thank you for applying to Contoso. Your application for Software Engineer Intern has been received.",
				false));

		assertThat(processor.process(email)).isEqualTo(InboundEmailState.AUTO_APPLIED);

		InboundEmail e = reload(u, email);
		assertThat(e.getApplicationId()).isNotEqualTo(old);
		assertThat(applications.get(u, e.getApplicationId()).title()).isEqualTo("Software Engineer Intern (R0003995)");
		assertThat(status(u, old)).isEqualTo(INTERVIEW);
	}

	@Test
	void confirmationForTheSameOrAnUnknownRequisitionIsLinked() {
		for (String title : List.of("Software Engineer Intern R0003986", "Software Engineer Intern")) {
			long u = user();
			long old = track(u, "Contoso", "Software Engineer Intern (R0003986)", INTERVIEW);
			long email = store(u, requisitionConfirmation("<" + java.util.UUID.randomUUID() + "@myworkday.com>", title));

			assertThat(processor.process(email)).as(title).isEqualTo(InboundEmailState.LINKED);
			InboundEmail e = reload(u, email);
			assertThat(e.getApplicationId()).as(title).isEqualTo(old);
			assertThat(e.getNote()).as(title).isEqualTo("Confirmation for an application that has moved on");
			assertThat(appCount(u)).as(title).isEqualTo(1);
		}
	}

	@Test
	void closeSecondFromATrackedEmployerIsNeverLinkedSilently() {
		long u = user();
		long app = track(u, "Contoso", "Data Analyst", INTERVIEW);
		long email = store(u, new EmailMessage("<close-second@contoso.com>", "jordan@contoso.com", "Jordan Lee",
				"Update", Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Sam, we got really good feedback on you from the team, but you were a close second. There is "
						+ "another role we would like to consider you for.",
				false));

		InboundEmailState state = processor.process(email);

		InboundEmail e = reload(u, email);
		assertThat(e.getDetectedStatus()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(state).isIn(InboundEmailState.PENDING_REVIEW, InboundEmailState.AUTO_APPLIED);
		assertThat(e.getApplicationId()).isEqualTo(app);
	}

	private static EmailMessage requisitionConfirmation(String messageId, String title) {
		return new EmailMessage(messageId, "contoso@myworkday.com", "Contoso", "Thank You For Applying!",
				Instant.parse("2026-12-02T10:00:00Z"),
				"Thank you for applying to Contoso. Your application for " + title + " has been received.", false);
	}

	private long user() {
		return testUsers.create().id();
	}

	private long track(long userId, String company, String title, ApplicationStatus status) {
		return applications.create(userId, new CreateApplicationCommand(company, title, null, null, null, null, null,
				null, null, null, null, null, status, TRACKED_AT)).id();
	}

	private long store(long userId, String fixture) {
		return store(userId, EmailFixtures.load(fixture));
	}

	private long store(long userId, EmailMessage message) {
		assertThat(emails.insertIfAbsent(userId, message, clock.instant())).isTrue();
		return jdbc.sql("SELECT id FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.params(userId, message.messageId())
			.query(Long.class)
			.single();
	}

	private static EmailMessage rewrite(EmailMessage m, String messageId) {
		return new EmailMessage(messageId, m.fromAddress(), m.fromName(), m.subject().replace("Fernway", "Lumora"),
				m.sentAt(), m.bodyText().replace("Fernway", "Lumora").replace("Java Developer", "Platform Engineer"),
				m.bulk());
	}

	private void ignore(long userId, String fromAddress, String fromName) {
		senderRules.upsert(userId, fromAddress, fromName, SenderRuleAction.IGNORE, clock.instant());
	}

	/** An email the classifier can't read (UNKNOWN). */
	private static EmailMessage unknown(String messageId, String fromAddress, String fromName) {
		return new EmailMessage(messageId, fromAddress, fromName, "Weekend plans",
				Instant.parse("2026-12-02T10:00:00Z"), "Hi Parker, are you free on Saturday?", false);
	}

	private static EmailMessage weakConfirmation(String messageId) {
		return new EmailMessage(messageId, "jane.doe@fernway.com", "Jane Doe", "Java Developer",
				Instant.parse("2026-12-02T10:00:00Z"),
				"Hi Parker,\n\nThank you for applying to Fernway. Your application for Java Developer has been "
						+ "received, and a recruiter will review it.\n\nBest,\nJane",
				false);
	}

	private InboundEmail reload(long userId, long emailId) {
		return emails.findByIdAndUserId(emailId, userId).orElseThrow();
	}

	private ApplicationStatus status(long userId, long appId) {
		return applications.get(userId, appId).status();
	}

	private int historySize(long userId, long appId) {
		List<StatusChangeView> history = statuses.history(userId, appId);
		return history.size();
	}

	private long appCount(long userId) {
		return jdbc.sql("SELECT count(*) FROM applications WHERE user_id = ?").param(userId).query(Long.class).single();
	}

}

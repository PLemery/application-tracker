package dev.parkerlemery.tracker.ingest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.FoundVia;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.applications.StatusTransitions;
import dev.parkerlemery.tracker.common.AppProperties;

/**
 * Turns one stored {@code RECEIVED} email into its outcome: classify, extract, load the owner's applications,
 * match, then apply the decision table (status change, new application, link, or review). The state change is in
 * the same transaction as its effects, so an email is acted on at most once.
 */
@Service
public class EmailProcessor {

	/** Automatic action needs a classification (and, to create, an extraction) at least this sure. */
	static final double THRESHOLD = 0.9;

	static final String NOTE_IGNORED = "Not a status update";

	static final String NOTE_UNSURE = "Not sure what this email means";

	static final String NOTE_MOVED_ON = "Confirmation for an application that has moved on";

	static final String NOTE_OLDER = "Older than the application's latest change";

	static final String NOTE_AMBIGUOUS = "Matches more than one application";

	static final String NOTE_CREATED = "Created application";

	static final String NOTE_NOT_A_JOB = "May not be about a job";

	static final String NOTE_NO_MATCH = "No matching application";

	static final String NOTE_NOT_ABOUT_A_JOB = "Not about a job";

	static final String NOTE_THREAD_REPLY = "Added to the application's emails";

	/**
	 * Wording that keeps an unreadable reply from a matched employer in review rather than just linked: an offer, or
	 * a decision or step no rule read ("we decided to go another way", "we'd like to bring you onsite").
	 */
	private static final java.util.regex.Pattern REPLY_NEEDS_REVIEW = java.util.regex.Pattern.compile(
			"\\boffer(?:s|ed)?\\b|\\bcongratulations\\b|\\bcompensation\\b|\\bstart date\\b"
					+ "|\\b(?:another|a different) way\\b|\\bon-?site\\b|\\b(?:next|final) round\\b",
			java.util.regex.Pattern.CASE_INSENSITIVE);

	/** Requisition ids: "R0003995", "JR12345", "REQ-1234", "2026-1234". */
	private static final java.util.regex.Pattern REQUISITION_ID = java.util.regex.Pattern
		.compile("\\b(?:R\\d{6,}|JR\\d{5,}|(?i:req)-?\\d{4,}|20\\d{2}-\\d{3,5})\\b");

	/** Statuses whose email, for a job not yet tracked, creates its application (rulings M2-R21, M2-R22). */
	private static final Set<ApplicationStatus> CREATING = EnumSet.of(ApplicationStatus.APPLIED, ApplicationStatus.OA,
			ApplicationStatus.INTERVIEW);

	static final String NOTE_FAILED = "Couldn't process automatically: ";

	static final String NOTE_IGNORED_SENDER = "Ignored: you asked to ignore this sender";

	static final String NOTE_SENT_BY_YOU = "Sent by you";

	/** Statuses past {@code APPLIED}: a confirmation for one of these is old news, not a move back. */
	private static final Set<ApplicationStatus> PAST_APPLIED = EnumSet.of(ApplicationStatus.OA,
			ApplicationStatus.INTERVIEW, ApplicationStatus.OFFER, ApplicationStatus.REJECTED, ApplicationStatus.GHOSTED,
			ApplicationStatus.WITHDRAWN);

	/** "your application", "your job application", "your candidacy". */
	private static final java.util.regex.Pattern YOUR_APPLICATION = java.util.regex.Pattern
		.compile("\\byour\\s+(?:job\\s+)?(?:application|candidacy)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

	private final InboundEmailRepository emails;

	private final SenderRuleRepository senderRules;

	private final EmailClassifier classifier;

	private final EmailFieldExtractor extractor;

	private final EmailMatcher matcher;

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final AppProperties properties;

	EmailProcessor(InboundEmailRepository emails, SenderRuleRepository senderRules, EmailClassifier classifier,
			EmailFieldExtractor extractor, EmailMatcher matcher, JobApplicationService applications,
			ApplicationStatusService statuses, JdbcClient jdbc, Clock clock, AppProperties properties) {
		this.emails = emails;
		this.senderRules = senderRules;
		this.classifier = classifier;
		this.extractor = extractor;
		this.matcher = matcher;
		this.applications = applications;
		this.statuses = statuses;
		this.jdbc = jdbc;
		this.clock = clock;
		this.properties = properties;
	}

	/** Processes the email if it is {@code RECEIVED}; otherwise returns its current state and does nothing. */
	@Transactional
	public InboundEmailState process(long emailId) {
		InboundEmail email = emails.findById(emailId).orElseThrow();
		if (email.getState() != InboundEmailState.RECEIVED) {
			return email.getState();
		}
		long userId = email.getUserId();
		// Gmail labels whole threads, so the owner's own replies land in the folder too: never employer mail.
		if (sentByOwner(email.getFromAddress(), ownerAddresses(userId))) {
			email.recordOutcome(InboundEmailState.IGNORED, null, null, null, null, null, null, null, NOTE_SENT_BY_YOU,
					now());
			emails.saveAndFlush(email);
			return InboundEmailState.IGNORED;
		}
		EmailMessage message = message(email);

		Classification classification = classifier.classify(message);
		EmailExtraction extraction = extractor.extract(message);
		SenderRuleAction rule = senderRules.find(userId, email.getFromAddress(), email.getFromName())
			.map(SenderRule::getAction)
			.orElse(null);
		Outcome outcome;
		if (rule == SenderRuleAction.IGNORE && ignorable(classification, message)) {
			outcome = new Outcome(InboundEmailState.IGNORED, null, null, NOTE_IGNORED_SENDER);
		}
		else {
			List<MatchCandidate> candidates = candidates(userId);
			MatchResult match = matcher.match(message, extraction, classification.status(), candidates);
			outcome = decide(userId, email, message, classification, extraction, match, candidates,
					rule == SenderRuleAction.TRUST);
		}
		email.recordOutcome(outcome.state(), classification.status(), confidence(classification.confidence()),
				classification.rule(), extraction.company(), extraction.title(), outcome.applicationId(),
				outcome.candidateIds(), outcome.note(), now());
		emails.saveAndFlush(email);
		return outcome.state();
	}

	/**
	 * Sends an email whose processing failed to review, in its own transaction (the failed one has rolled back).
	 * Only a {@code RECEIVED} email changes.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void markFailed(long emailId, String reason) {
		InboundEmail email = emails.findById(emailId).orElseThrow();
		if (email.getState() != InboundEmailState.RECEIVED) {
			return;
		}
		email.recordOutcome(InboundEmailState.PENDING_REVIEW, null, null, null, null, null, null, null,
				NOTE_FAILED + reason, now());
		emails.saveAndFlush(email);
	}

	/** Whether {@code fromAddress} is one of the owner's addresses, trimmed and ignoring case. */
	static boolean sentByOwner(String fromAddress, Collection<String> ownerAddresses) {
		if (fromAddress == null || fromAddress.isBlank()) {
			return false;
		}
		String from = fromAddress.strip();
		return ownerAddresses.stream().anyMatch(a -> a != null && !a.isBlank() && a.strip().equalsIgnoreCase(from));
	}

	/** The mailbox login ({@code app.mail.username}), {@code app.owner-email}, and the account's own email. */
	private List<String> ownerAddresses(long userId) {
		List<String> addresses = new ArrayList<>();
		if (properties.mail() != null) {
			addresses.add(properties.mail().username());
		}
		addresses.add(properties.ownerEmail());
		jdbc.sql("SELECT email FROM users WHERE id = ?").param(userId).query(String.class).optional()
			.ifPresent(addresses::add);
		return addresses;
	}

	/**
	 * Whether an ignored sender's email may be ignored: only one the pipeline couldn't act on anyway (IGNORE, UNKNOWN
	 * or below the threshold), and never a possible rejection: a detected rejection at any confidence, or any email
	 * with rejection wording (the safety net's check), even one no rule could read. A confident status is never
	 * overridden.
	 */
	static boolean ignorable(Classification classification, EmailMessage message) {
		if (classification.status() == DetectedStatus.REJECTED || RuleClassifier.isRejectionCapped(classification)
				|| RuleClassifier.hasRejectionSignal(message)) {
			return false;
		}
		return classification.status() == DetectedStatus.IGNORE || classification.status() == DetectedStatus.UNKNOWN
				|| classification.confidence() < THRESHOLD;
	}

	private Outcome decide(long userId, InboundEmail email, EmailMessage message, Classification classification,
			EmailExtraction extraction, MatchResult match, List<MatchCandidate> candidates, boolean trustedSender) {
		Long linked = match.kind() == MatchResult.Kind.MATCHED ? match.applicationId() : null;
		// Rows 1 and 2: nothing to act on. An ignored email is linked only when it is about the owner's application
		// ("Your application was viewed"): a posting or alert naming a tracked company is not.
		if (classification.status() == DetectedStatus.IGNORE && classification.confidence() >= THRESHOLD) {
			return new Outcome(InboundEmailState.IGNORED, aboutAnApplication(message) ? linked : null, null,
					NOTE_IGNORED);
		}
		// Ruling M2-R23: unreadable mail with no sign of a job (a shared document, a newsletter) is not review work.
		// Rejection wording still keeps it in review.
		// Never for mail from an employer we track (matched or ambiguous): "Can you do Thursday at 2?" is review work.
		if (classification.status() == DetectedStatus.UNKNOWN && match.kind() == MatchResult.Kind.NONE
				&& JobEvidence.score(message, trustedSender) == 0 && !RuleClassifier.hasRejectionSignal(message)) {
			return new Outcome(InboundEmailState.IGNORED, null, null, NOTE_NOT_ABOUT_A_JOB);
		}
		// A thread reply ("Its Microsoft Teams", an out-of-office) from the one employer it matches is just linked,
		// unless it might hold a decision or an offer.
		if (classification.status() == DetectedStatus.UNKNOWN && match.kind() == MatchResult.Kind.MATCHED
				&& !RuleClassifier.hasRejectionSignal(message)
				&& !REPLY_NEEDS_REVIEW.matcher(RuleClassifier.text(message)).find()) {
			return linked(match.applicationId(), NOTE_THREAD_REPLY);
		}
		Optional<ApplicationStatus> target = classification.status().toStatus();
		if (target.isEmpty() || classification.confidence() < THRESHOLD) {
			return new Outcome(InboundEmailState.PENDING_REVIEW, linked, candidateIds(match), NOTE_UNSURE);
		}
		ApplicationStatus to = target.get();
		return switch (match.kind()) {
			case MATCHED -> {
				Optional<String> newTitle = anotherRequisition(userId, match.applicationId(), message, extraction, to,
						candidates);
				if (newTitle.isPresent()) {
					String company = candidate(match.applicationId(), candidates).companyName();
					yield unmatched(userId, email, message, to, new EmailExtraction(company, newTitle.get(), THRESHOLD),
							trustedSender);
				}
				Outcome outcome = matched(userId, email, match.applicationId(), to, candidates);
				// Only an email that was acted on names the role; one held for review might be about another.
				if (outcome.state() == InboundEmailState.LINKED || outcome.state() == InboundEmailState.AUTO_APPLIED) {
					fillPlaceholderTitle(userId, match.applicationId(), extraction, candidates);
				}
				yield outcome;
			}
			// Row 8.
			case AMBIGUOUS -> new Outcome(InboundEmailState.PENDING_REVIEW, null, candidateIds(match), NOTE_AMBIGUOUS);
			case NONE -> unmatched(userId, email, message, to, extraction, trustedSender);
		};
	}

	/** Rows 3 to 7. */
	private Outcome matched(long userId, InboundEmail email, long appId, ApplicationStatus to,
			List<MatchCandidate> candidates) {
		ApplicationStatus current = candidates.stream()
			.filter(c -> c.applicationId() == appId)
			.findFirst()
			.orElseThrow()
			.status();
		if (current == to) {
			return linked(appId, "Already " + to.label());
		}
		if (to == ApplicationStatus.APPLIED && PAST_APPLIED.contains(current)) {
			return linked(appId, NOTE_MOVED_ON);
		}
		// Checked before applyAutomated: its own check would throw and mark this transaction rollback-only.
		// Ruling M2-R18: only an old confirmation is just linked; an old status change (a rejection that arrived
		// late, say) goes to review so it is never silently lost.
		Instant sentAt = email.getReceivedAt();
		if (statuses.latestChangeAt(userId, appId).filter(sentAt::isBefore).isPresent()) {
			return to == ApplicationStatus.APPLIED ? linked(appId, NOTE_OLDER)
					: new Outcome(InboundEmailState.PENDING_REVIEW, appId, null, NOTE_OLDER);
		}
		if (!StatusTransitions.isAllowed(current, to)) {
			return new Outcome(InboundEmailState.PENDING_REVIEW, appId, null,
					"Can't move from " + current.label() + " to " + to.label() + " automatically");
		}
		statuses.applyAutomated(userId, appId, to, ChangedBy.EMAIL, sentAt, email.getId());
		return new Outcome(InboundEmailState.AUTO_APPLIED, appId, null, "Moved to " + to.label());
	}

	/**
	 * A confirmation matched to an application that has moved on is for another job at the company when the email
	 * names a requisition id and the application is known by a different one (in its title, its job URL or an email
	 * linked to it). Returns the new application's title: the extracted one, with the email's id appended when it is
	 * the old application's title. Empty, so the email is linked as before, when either id is unknown.
	 */
	private Optional<String> anotherRequisition(long userId, long appId, EmailMessage message,
			EmailExtraction extraction, ApplicationStatus to, List<MatchCandidate> candidates) {
		MatchCandidate app = candidate(appId, candidates);
		if (to != ApplicationStatus.APPLIED || !PAST_APPLIED.contains(app.status()) || extraction.title() == null) {
			return Optional.empty();
		}
		Set<String> emailIds = requisitionIds(message.subject() + "\n" + message.bodyText());
		if (emailIds.isEmpty()) {
			return Optional.empty();
		}
		StringBuilder known = new StringBuilder(app.title());
		jdbc.sql("SELECT job_url FROM applications WHERE id = ? AND user_id = ?").params(appId, userId)
			.query(String.class).optional().ifPresent(url -> known.append('\n').append(url));
		jdbc.sql("SELECT coalesce(subject, '') || ' ' || coalesce(body_text, '') FROM inbound_emails"
				+ " WHERE application_id = ? AND user_id = ?").params(appId, userId)
			.query(String.class).list().forEach(text -> known.append('\n').append(text));
		Set<String> appIds = requisitionIds(known.toString());
		if (appIds.isEmpty() || appIds.stream().anyMatch(emailIds::contains)) {
			return Optional.empty();
		}
		String title = extraction.title().strip();
		return Optional.of(title.equalsIgnoreCase(app.title().strip())
				? title + " (" + emailIds.iterator().next() + ")" : title);
	}

	/** The requisition ids in {@code text}, upper-cased and without a hyphen after "REQ", in order. */
	static Set<String> requisitionIds(String text) {
		Set<String> ids = new java.util.LinkedHashSet<>();
		java.util.regex.Matcher m = REQUISITION_ID.matcher(text == null ? "" : text);
		while (m.find()) {
			ids.add(m.group().toUpperCase(Locale.ROOT).replaceFirst("^REQ-", "REQ"));
		}
		return ids;
	}

	private static MatchCandidate candidate(long appId, List<MatchCandidate> candidates) {
		return candidates.stream().filter(c -> c.applicationId() == appId).findFirst().orElseThrow();
	}

	/**
	 * Ruling M2-R21: a placeholder application takes the first real title an email gives it, but only when it is
	 * its company's only application (otherwise the title could belong to another of them).
	 */
	private void fillPlaceholderTitle(long userId, long appId, EmailExtraction extraction,
			List<MatchCandidate> candidates) {
		if (extraction.title() == null || extraction.confidence() < THRESHOLD) {
			return;
		}
		MatchCandidate app = candidates.stream().filter(c -> c.applicationId() == appId).findFirst().orElseThrow();
		String key = Names.companyKey(app.companyName());
		long atCompany = candidates.stream().filter(c -> Names.companyKey(c.companyName()).equals(key)).count();
		if (EmailMatcher.isPlaceholder(app.title()) && atCompany == 1) {
			applications.fillPlaceholderTitle(userId, appId, EmailMatcher.PLACEHOLDER_TITLE, extraction.title());
		}
	}

	/**
	 * Rows 9 and 10. A confirmation, assessment or interview for a job not yet tracked creates its application at
	 * that status with the extracted title (ruling M2-R22, amended: an assessment or interview needs a real title). A
	 * confirmation naming the company but no role gets the {@link EmailMatcher#PLACEHOLDER_TITLE} (ruling M2-R21). A rejection or offer never creates one. A trusted sender
	 * adds job evidence; it never changes the confidence threshold.
	 */
	private Outcome unmatched(long userId, InboundEmail email, EmailMessage message, ApplicationStatus to,
			EmailExtraction extraction, boolean trustedSender) {
		boolean aboutAJob = JobEvidence.score(message, trustedSender) >= JobEvidence.REQUIRED;
		// The placeholder only for a confirmation: an assessment or interview needs a real title (M2-R22 as amended).
		String title = extraction.confidence() >= THRESHOLD ? extraction.title()
				: to == ApplicationStatus.APPLIED && extraction.company() != null && extraction.title() == null
						? EmailMatcher.PLACEHOLDER_TITLE : null;
		if (CREATING.contains(to) && title != null && aboutAJob) {
			CreateApplicationCommand cmd = new CreateApplicationCommand(extraction.company(), title, null,
					null, foundVia(email.getFromAddress()), null, null, null, null, null, null, null,
					to, email.getReceivedAt());
			long appId = applications.createFromEmail(userId, cmd, email.getId()).id();
			return new Outcome(InboundEmailState.AUTO_APPLIED, appId, null, NOTE_CREATED);
		}
		return new Outcome(InboundEmailState.PENDING_REVIEW, null, null, aboutAJob ? NOTE_NO_MATCH : NOTE_NOT_A_JOB);
	}

	/** Whether the email speaks of the reader's own application or candidacy. */
	static boolean aboutAnApplication(EmailMessage message) {
		return YOUR_APPLICATION.matcher(RuleClassifier.text(message)).find();
	}

	/** The owner's applications with their companies. */
	List<MatchCandidate> candidates(long userId) {
		return jdbc.sql("""
				SELECT a.id, c.name, c.domain, a.title, a.status
				  FROM applications a
				  JOIN companies c ON c.id = a.company_id AND c.user_id = a.user_id
				 WHERE a.user_id = ?
				 ORDER BY a.id""")
			.param(userId)
			.query((rs, i) -> new MatchCandidate(rs.getLong("id"), rs.getString("name"), rs.getString("domain"),
					rs.getString("title"), ApplicationStatus.valueOf(rs.getString("status"))))
			.list();
	}

	/** LinkedIn or Indeed when the sender is one of their domains (or a subdomain), else null. */
	static FoundVia foundVia(String fromAddress) {
		if (fromAddress == null || fromAddress.indexOf('@') < 0) {
			return null;
		}
		String host = fromAddress.substring(fromAddress.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
		if (isUnder(host, "linkedin.com")) {
			return FoundVia.LINKEDIN;
		}
		if (isUnder(host, "indeed.com") || isUnder(host, "indeedemail.com")) {
			return FoundVia.INDEED;
		}
		return null;
	}

	private static boolean isUnder(String host, String domain) {
		return host.equals(domain) || host.endsWith("." + domain);
	}

	private static Long[] candidateIds(MatchResult match) {
		return match.kind() == MatchResult.Kind.AMBIGUOUS ? match.candidateIds().toArray(Long[]::new) : null;
	}

	private static Outcome linked(long appId, String note) {
		return new Outcome(InboundEmailState.LINKED, appId, null, note);
	}

	private static EmailMessage message(InboundEmail e) {
		return new EmailMessage(e.getMessageId(), e.getFromAddress(), e.getFromName(), e.getSubject(),
				e.getReceivedAt(), e.getBodyText(), e.isBulk());
	}

	private static BigDecimal confidence(double value) {
		return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private record Outcome(InboundEmailState state, Long applicationId, Long[] candidateIds, String note) {
	}

}

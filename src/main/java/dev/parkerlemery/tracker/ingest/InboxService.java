package dev.parkerlemery.tracker.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.InvalidTransitionException;
import dev.parkerlemery.tracker.applications.JobApplication;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.applications.StatusTransitions;
import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.DateFormats;
import dev.parkerlemery.tracker.common.NotFoundException;

/**
 * The review queue: emails the pipeline wasn't sure about ({@code PENDING_REVIEW}) wait here until the user accepts
 * or dismisses them, and handled emails can be reopened. Every lookup is scoped to the user; another user's email or
 * application is a 404.
 */
@Service
public class InboxService {

	static final String ALREADY_HANDLED = "This email was already handled";

	static final String CANNOT_REOPEN = "This email can't be reopened";

	static final String ONE_TARGET = "Choose an application, or give a company and title for a new one";

	static final String NOTE_DISMISSED = "Dismissed";

	static final String NOTE_REOPENED = "Reopened for review";

	static final String ACCEPTED_PREFIX = "Accepted: ";

	static final int MAX_HANDLED = 200;

	/** Every state but these is a handled email. */
	private static final Set<InboundEmailState> NOT_HANDLED = EnumSet.of(InboundEmailState.RECEIVED,
			InboundEmailState.PENDING_REVIEW);

	private static final Set<InboundEmailState> REOPENABLE = EnumSet.of(InboundEmailState.LINKED,
			InboundEmailState.IGNORED, InboundEmailState.DISMISSED);

	private final InboundEmailRepository emails;

	private final SenderRuleRepository senderRules;

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	private final UserService users;

	private final DateFormats dates;

	private final JdbcClient jdbc;

	private final Clock clock;

	InboxService(InboundEmailRepository emails, SenderRuleRepository senderRules, JobApplicationService applications,
			ApplicationStatusService statuses, UserService users, DateFormats dates, JdbcClient jdbc, Clock clock) {
		this.emails = emails;
		this.senderRules = senderRules;
		this.applications = applications;
		this.statuses = statuses;
		this.users = users;
		this.dates = dates;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Emails waiting for review, oldest first. */
	@Transactional(readOnly = true)
	public List<InboxItem> pending(long userId) {
		return items(userId,
				emails.findByUserIdAndStateOrderByReceivedAtAscIdAsc(userId, InboundEmailState.PENDING_REVIEW));
	}

	/** Emails already handled (automatically or by the user), most recently processed first. */
	@Transactional(readOnly = true)
	public List<InboxItem> handled(long userId, int limit) {
		int capped = Math.clamp(limit, 1, MAX_HANDLED);
		return items(userId,
				emails.findByUserIdAndStateNotInOrderByProcessedAtDescIdDesc(userId, NOT_HANDLED, Limit.of(capped)));
	}

	@Transactional(readOnly = true)
	public long pendingCount(long userId) {
		return emails.countByUserIdAndState(userId, InboundEmailState.PENDING_REVIEW);
	}

	@Transactional(readOnly = true)
	public InboxItem get(long userId, long id) {
		return item(userId, requireOwned(userId, id));
	}

	/**
	 * Resolves a pending email. An existing application moves to {@code status} (if non-null) dated by the email; a
	 * new application starts at {@code status} (default {@code APPLIED}). The email becomes {@code ACCEPTED} and
	 * linked. A date or transition problem is checked before anything is written, so the email stays pending.
	 */
	@Transactional
	public InboxItem accept(long userId, long id, AcceptCommand cmd) {
		InboundEmail email = requireOwned(userId, id);
		Target target = target(cmd);
		requireState(email, EnumSet.of(InboundEmailState.PENDING_REVIEW), ALREADY_HANDLED);
		// Claim the email first: a concurrent accept fails here on the version check (or waits for the row lock and
		// then fails), before either one touches an application.
		resolve(email, InboundEmailState.ACCEPTED, email.getApplicationId(), ACCEPTED_PREFIX.strip());
		long appId;
		String outcome;
		if (target == Target.EXISTING) {
			appId = cmd.applicationId();
			outcome = acceptForExisting(userId, email, appId, cmd.status());
		}
		else {
			appId = create(userId, email, cmd);
			outcome = "Created application";
		}
		resolve(email, InboundEmailState.ACCEPTED, appId, ACCEPTED_PREFIX + outcome);
		if (cmd.trustSender()) {
			remember(userId, email, SenderRuleAction.TRUST);
		}
		return item(userId, email);
	}

	/** Puts a pending email aside with no effect on any application. */
	@Transactional
	public void dismiss(long userId, long id) {
		dismiss(userId, id, false);
	}

	/**
	 * Puts a pending email aside with no effect on any application; with {@code ignoreSender}, the sender's future
	 * emails that the pipeline can't act on are ignored instead of queued (a {@link SenderRuleAction#IGNORE} rule).
	 */
	@Transactional
	public void dismiss(long userId, long id, boolean ignoreSender) {
		InboundEmail email = requireOwned(userId, id);
		requireState(email, EnumSet.of(InboundEmailState.PENDING_REVIEW), ALREADY_HANDLED);
		resolve(email, InboundEmailState.DISMISSED, email.getApplicationId(), NOTE_DISMISSED);
		if (ignoreSender) {
			remember(userId, email, SenderRuleAction.IGNORE);
		}
	}

	/** The user's sender rules, by address then display name. */
	@Transactional(readOnly = true)
	public List<SenderRuleView> senderRules(long userId) {
		return senderRules.findByUserIdOrderByFromAddressAscFromNameAscIdAsc(userId)
			.stream()
			.map(SenderRule::toView)
			.toList();
	}

	/** Removes one of the user's sender rules; another user's (or a missing) rule is a 404. */
	@Transactional
	public void deleteSenderRule(long userId, long ruleId) {
		if (senderRules.deleteOwned(ruleId, userId) == 0) {
			throw new NotFoundException("Sender rule");
		}
	}

	/**
	 * Sends a linked, ignored or dismissed email back to review, marked as reopened so {@code email-requeue} leaves it
	 * for the user.
	 */
	@Transactional
	public InboxItem reopen(long userId, long id) {
		InboundEmail email = requireOwned(userId, id);
		requireState(email, REOPENABLE, CANNOT_REOPEN);
		email.markReopened(now());
		resolve(email, InboundEmailState.PENDING_REVIEW, email.getApplicationId(), NOTE_REOPENED);
		return item(userId, email);
	}

	/** The emails linked to one of the user's applications, oldest first. */
	@Transactional(readOnly = true)
	public List<LinkedEmailView> forApplication(long userId, long appId) {
		applications.requireOwned(userId, appId);
		return emails.findByUserIdAndApplicationIdOrderByReceivedAtAscIdAsc(userId, appId)
			.stream()
			.map(e -> new LinkedEmailView(e.getId(), e.getReceivedAt(), e.getSubject(), e.getState(), e.getNote()))
			.toList();
	}

	/** All the user's applications as select options, by company then title (labels as in {@link InboxItem}). */
	@Transactional(readOnly = true)
	public List<InboxItem.CandidateView> applicationOptions(long userId) {
		return jdbc.sql("""
				SELECT a.id, c.name, a.title, a.status
				  FROM applications a
				  JOIN companies c ON c.id = a.company_id AND c.user_id = a.user_id
				 WHERE a.user_id = :userId
				 ORDER BY lower(c.name), lower(a.title), a.id""")
			.param("userId", userId)
			.query((rs, i) -> new InboxItem.CandidateView(rs.getLong("id"),
					rs.getString("name") + " — " + rs.getString("title"),
					ApplicationStatus.valueOf(rs.getString("status"))))
			.list();
	}

	/**
	 * Checks the move before calling {@code applyAutomated}: an exception thrown inside it would mark this
	 * transaction rollback-only. Returns the outcome text.
	 */
	private String acceptForExisting(long userId, InboundEmail email, long appId, ApplicationStatus to) {
		JobApplication app = applications.requireOwned(userId, appId);
		if (to == null) {
			return "Linked with no status change";
		}
		ApplicationStatus current = app.getStatus();
		if (current == to) {
			return "Already " + to.label();
		}
		Instant sentAt = email.getReceivedAt();
		Optional<Instant> latest = statuses.latestChangeAt(userId, appId).filter(sentAt::isBefore);
		if (latest.isPresent()) {
			String date = dates.date(latest.get(), users.timezoneOf(userId));
			throw new BadRequestException("This email is older than the application's latest change (" + date
					+ "), so it can't change the status. Accept it with no status change instead.");
		}
		if (!StatusTransitions.isAllowed(current, to)) {
			throw new InvalidTransitionException(current, to);
		}
		statuses.applyAutomated(userId, appId, to, ChangedBy.EMAIL, sentAt, email.getId());
		return "Moved to " + to.label();
	}

	private long create(long userId, InboundEmail email, AcceptCommand cmd) {
		ApplicationStatus status = cmd.status() == null ? ApplicationStatus.APPLIED : cmd.status();
		CreateApplicationCommand create = new CreateApplicationCommand(cmd.newCompanyName().strip(),
				cmd.newTitle().strip(), null, null, EmailProcessor.foundVia(email.getFromAddress()), null, null, null,
				null, null, null, null, status, email.getReceivedAt());
		return applications.createFromEmail(userId, create, email.getId()).id();
	}

	/** Exactly one of an existing application or a new company and title. */
	private static Target target(AcceptCommand cmd) {
		if (cmd == null) {
			throw new BadRequestException(ONE_TARGET);
		}
		boolean anyNew = present(cmd.newCompanyName()) || present(cmd.newTitle());
		boolean fullNew = present(cmd.newCompanyName()) && present(cmd.newTitle());
		if (cmd.applicationId() != null && !anyNew) {
			return Target.EXISTING;
		}
		if (cmd.applicationId() == null && fullNew) {
			return Target.NEW;
		}
		throw new BadRequestException(ONE_TARGET);
	}

	private static boolean present(String s) {
		return s != null && !s.isBlank();
	}

	/** Saves a rule for the email's sender (address and display name), replacing any rule it already has. */
	private void remember(long userId, InboundEmail email, SenderRuleAction action) {
		senderRules.upsert(userId, email.getFromAddress(), email.getFromName(), action, now());
	}

	private InboundEmail requireOwned(long userId, long id) {
		return emails.findByIdAndUserId(id, userId).orElseThrow(() -> new NotFoundException("Email"));
	}

	private static void requireState(InboundEmail email, Set<InboundEmailState> allowed, String message) {
		if (!allowed.contains(email.getState())) {
			throw new ConflictException(message);
		}
	}

	/**
	 * Writes the user's decision. A concurrent decision on the same email (the {@code @Version} check) is the same
	 * 409 as a second request; throwing rolls back everything this transaction did.
	 */
	private void resolve(InboundEmail email, InboundEmailState state, Long appId, String note) {
		email.resolve(state, appId, note, now());
		try {
			emails.saveAndFlush(email);
		}
		catch (OptimisticLockingFailureException ex) {
			throw new ConflictException(ALREADY_HANDLED);
		}
	}

	private InboxItem item(long userId, InboundEmail email) {
		return items(userId, List.of(email)).getFirst();
	}

	/** Builds the views with one label query for every linked and candidate application. */
	private List<InboxItem> items(long userId, List<InboundEmail> list) {
		Set<Long> ids = new LinkedHashSet<>();
		for (InboundEmail e : list) {
			if (e.getApplicationId() != null) {
				ids.add(e.getApplicationId());
			}
			ids.addAll(candidateIds(e));
		}
		Map<Long, InboxItem.CandidateView> apps = applicationViews(userId, ids);
		return list.stream().map(e -> {
			InboxItem.CandidateView linked = e.getApplicationId() == null ? null : apps.get(e.getApplicationId());
			List<InboxItem.CandidateView> candidates = candidateIds(e).stream()
				.distinct()
				.map(apps::get)
				.filter(Objects::nonNull)
				.toList();
			return new InboxItem(e.getId(), e.getFromAddress(), e.getFromName(), e.getSubject(), e.getReceivedAt(),
					e.getBodyText(), e.getState(), e.getDetectedStatus(), e.getConfidence(), e.getRule(), e.getNote(),
					e.getExtractedCompany(), e.getExtractedTitle(), e.getApplicationId(),
					linked == null ? null : linked.label(), candidates);
		}).toList();
	}

	private static List<Long> candidateIds(InboundEmail e) {
		Long[] ids = e.getCandidateIds();
		return ids == null ? List.of() : Arrays.stream(ids).filter(Objects::nonNull).toList();
	}

	/** The user's own existing applications among the ids; anything else is simply absent. */
	private Map<Long, InboxItem.CandidateView> applicationViews(long userId, Collection<Long> ids) {
		Map<Long, InboxItem.CandidateView> views = new HashMap<>();
		if (ids.isEmpty()) {
			return views;
		}
		jdbc.sql("""
				SELECT a.id, c.name, a.title, a.status
				  FROM applications a
				  JOIN companies c ON c.id = a.company_id AND c.user_id = a.user_id
				 WHERE a.user_id = :userId AND a.id IN (:ids)""")
			.param("userId", userId)
			.param("ids", List.copyOf(ids))
			.query((rs, i) -> new InboxItem.CandidateView(rs.getLong("id"),
					rs.getString("name") + " — " + rs.getString("title"),
					ApplicationStatus.valueOf(rs.getString("status"))))
			.list()
			.forEach(v -> views.put(v.applicationId(), v));
		return views;
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private enum Target {

		EXISTING, NEW

	}

}

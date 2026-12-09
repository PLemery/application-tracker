package dev.parkerlemery.tracker.applications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;

/**
 * The only code that changes an application's status after creation. Every change appends a
 * {@code status_history} row (rows are never edited, apart from {@code reverted_by_id} set by an
 * undo), then {@link #recomputeDerived} rebuilds the application's status fields from the history.
 */
@Service
public class ApplicationStatusService {

	static final String NOTHING_TO_UNDO = "Nothing to undo";

	/** Tolerance for clock skew between the client and the server. */
	private static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(1);

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

	private final JobApplicationService applications;

	private final JobApplicationRepository applicationRepository;

	private final StatusHistoryRepository history;

	private final UserService users;

	private final Clock clock;

	ApplicationStatusService(JobApplicationService applications, JobApplicationRepository applicationRepository,
			StatusHistoryRepository history, UserService users, Clock clock) {
		this.applications = applications;
		this.applicationRepository = applicationRepository;
		this.history = history;
		this.users = users;
		this.clock = clock;
	}

	/**
	 * A manual move. {@code expectedCurrent}, when non-null, is the status the user last saw; if
	 * the application has moved on since (another tab), the change is refused.
	 */
	@Transactional
	public ApplicationDetails changeStatus(long userId, long appId, ApplicationStatus to, Instant occurredAt,
			ApplicationStatus expectedCurrent) {
		JobApplication app = applications.requireOwned(userId, appId);
		if (expectedCurrent != null && expectedCurrent != app.getStatus()) {
			throw new ConflictException("This application is now " + app.getStatus().label() + ". Reload and try again.");
		}
		requireAllowed(app.getStatus(), to);
		append(userId, app, to, occurredAt, ChangedBy.MANUAL, false, null);
		return applications.get(userId, appId);
	}

	/**
	 * A change detected by automation (email, scheduler, extension). Moving to the current status
	 * is a no-op that writes nothing.
	 */
	@Transactional
	public Optional<StatusChangeView> applyAutomated(long userId, long appId, ApplicationStatus to, ChangedBy by,
			Instant occurredAt, Long inboundEmailId) {
		if (by == null || by == ChangedBy.MANUAL) {
			throw new IllegalArgumentException("Automated changes need a non-manual source, got " + by);
		}
		JobApplication app = applications.requireOwned(userId, appId);
		if (app.getStatus() == to) {
			return Optional.empty();
		}
		requireAllowed(app.getStatus(), to);
		return Optional.of(StatusChangeView.of(append(userId, app, to, occurredAt, by, false, inboundEmailId)));
	}

	/** Fixes a mistake: any status other than the current one, recorded as a manual correction. */
	@Transactional
	public ApplicationDetails correctStatus(long userId, long appId, ApplicationStatus to, Instant occurredAt) {
		JobApplication app = applications.requireOwned(userId, appId);
		if (app.getStatus() == to) {
			throw new InvalidTransitionException(app.getStatus(), to);
		}
		append(userId, app, to, occurredAt, ChangedBy.MANUAL, true, null);
		return applications.get(userId, appId);
	}

	/** Reverts the latest effective change; the creation row can't be undone. */
	@Transactional
	public ApplicationDetails undoLastChange(long userId, long appId) {
		JobApplication app = applications.requireOwned(userId, appId);
		StatusHistoryEntry target = history.findLatestEffective(appId)
			.filter(row -> row.getOldStatus() != null)
			.orElseThrow(() -> new ConflictException(NOTHING_TO_UNDO));
		Instant now = now();
		StatusHistoryEntry undoRow = history.saveAndFlush(new StatusHistoryEntry(appId, app.getStatus(),
				target.getOldStatus(), now, now, ChangedBy.MANUAL, false, true, null));
		target.markRevertedBy(undoRow.getId());
		history.saveAndFlush(target);
		recomputeDerived(app, now);
		return applications.get(userId, appId);
	}

	/** When the application's latest effective change happened ({@code occurred_at}); empty if it has none. */
	@Transactional(readOnly = true)
	public Optional<Instant> latestChangeAt(long userId, long appId) {
		applications.requireOwned(userId, appId);
		return history.findLatestEffective(appId).map(StatusHistoryEntry::getOccurredAt);
	}

	/** The application's status history, oldest first. */
	@Transactional(readOnly = true)
	public List<StatusChangeView> history(long userId, long appId) {
		applications.requireOwned(userId, appId);
		return history.findByApplicationIdOrderByIdAsc(appId).stream().map(StatusChangeView::of).toList();
	}

	/**
	 * Rebuilds the derived fields from the history: status and {@code last_status_change_at} from
	 * the newest row, {@code applied_at} from the earliest effective move to APPLIED. Every status
	 * operation ends here.
	 */
	void recomputeDerived(JobApplication app, Instant now) {
		StatusHistoryEntry newest = history.findFirstByApplicationIdOrderByIdDesc(app.getId()).orElseThrow();
		Instant appliedAt = history.findFirstEffectiveOccurredAt(app.getId(), ApplicationStatus.APPLIED);
		app.applyDerivedStatus(newest.getNewStatus(), appliedAt, newest.getOccurredAt(), now);
		applicationRepository.saveAndFlush(app);
	}

	private StatusHistoryEntry append(long userId, JobApplication app, ApplicationStatus to, Instant occurredAt,
			ChangedBy by, boolean correction, Long inboundEmailId) {
		Instant now = now();
		Instant at = validOccurredAt(userId, app.getId(), occurredAt, now);
		StatusHistoryEntry row = history
			.saveAndFlush(new StatusHistoryEntry(app.getId(), app.getStatus(), to, at, now, by, correction, false,
					inboundEmailId));
		recomputeDerived(app, now);
		return row;
	}

	/** Null means now; otherwise at most a minute ahead and not before the latest effective change. */
	private Instant validOccurredAt(long userId, long appId, Instant occurredAt, Instant now) {
		if (occurredAt == null) {
			return now;
		}
		Instant at = occurredAt.truncatedTo(ChronoUnit.MICROS);
		if (at.isAfter(now.plus(FUTURE_TOLERANCE))) {
			throw new BadRequestException("The status date cannot be in the future");
		}
		history.findLatestEffective(appId)
			.map(StatusHistoryEntry::getOccurredAt)
			.filter(at::isBefore)
			.ifPresent(previous -> {
				String date = DATE.withZone(users.timezoneOf(userId)).format(previous);
				throw new BadRequestException("The date can't be earlier than the previous change (" + date + ")");
			});
		return at;
	}

	private static void requireAllowed(ApplicationStatus from, ApplicationStatus to) {
		if (!StatusTransitions.isAllowed(from, to)) {
			throw new InvalidTransitionException(from, to);
		}
	}

	/** Postgres stores microseconds; truncating keeps returned views equal to what is re-read. */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

}

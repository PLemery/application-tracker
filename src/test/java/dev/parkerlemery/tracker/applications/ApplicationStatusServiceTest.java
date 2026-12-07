package dev.parkerlemery.tracker.applications;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OFFER;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static dev.parkerlemery.tracker.applications.ChangedBy.EMAIL;
import static dev.parkerlemery.tracker.applications.ChangedBy.MANUAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationStatusServiceTest {

	@Autowired
	ApplicationStatusService status;

	@Autowired
	JobApplicationService applications;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private long create(TestUser u, ApplicationStatus initial, Instant at) {
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", null, null, null, null, null, null, null,
				null, null, null, initial, at);
		return applications.create(u.id(), cmd).id();
	}

	private long historyCount(long appId) {
		return jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?").param(appId)
			.query(Long.class)
			.single();
	}

	@Test
	void changeWritesHistoryAndUpdatesDerivedFields() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, now().minus(Duration.ofDays(10)));
		ApplicationDetails before = applications.get(u.id(), app);
		Instant t = now().minus(Duration.ofDays(2));

		ApplicationDetails after = status.changeStatus(u.id(), app, APPLIED, t, SAVED);

		assertThat(after.status()).isEqualTo(APPLIED);
		assertThat(after.appliedAt()).isEqualTo(t);
		assertThat(after.lastStatusChangeAt()).isEqualTo(t);
		assertThat(after.updatedAt()).isAfterOrEqualTo(before.updatedAt());
		assertThat(after.version()).isGreaterThan(before.version());
		assertThat(after).isEqualTo(applications.get(u.id(), app));

		List<StatusChangeView> history = status.history(u.id(), app);
		assertThat(history).hasSize(2);
		StatusChangeView row = history.get(1);
		assertThat(row.oldStatus()).isEqualTo(SAVED);
		assertThat(row.newStatus()).isEqualTo(APPLIED);
		assertThat(row.occurredAt()).isEqualTo(t);
		assertThat(row.changedBy()).isEqualTo(MANUAL);
		assertThat(row.correction()).isFalse();
		assertThat(row.undo()).isFalse();
		assertThat(row.revertedById()).isNull();
	}

	@Test
	void nullOccurredAtMeansNow() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, null);
		Instant before = now();
		ApplicationDetails after = status.changeStatus(u.id(), app, APPLIED, null, null);
		assertThat(after.appliedAt()).isBetween(before, now());
	}

	@Test
	void disallowedMoveThrowsAndWritesNothing() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, null);
		ApplicationDetails before = applications.get(u.id(), app);

		assertThatThrownBy(() -> status.changeStatus(u.id(), app, OA, null, SAVED))
			.isInstanceOf(InvalidTransitionException.class)
			.isInstanceOf(ConflictException.class)
			.hasMessage("Can't move from Saved to OA");

		assertThat(historyCount(app)).isEqualTo(1);
		assertThat(applications.get(u.id(), app)).isEqualTo(before);
	}

	@Test
	void staleExpectedStatusIsConflict() { // two tabs: both saw APPLIED
		TestUser u = testUsers.create();
		long app = create(u, SAVED, now().minus(Duration.ofDays(3)));
		status.changeStatus(u.id(), app, APPLIED, null, SAVED);

		status.changeStatus(u.id(), app, OA, null, APPLIED);
		assertThatThrownBy(() -> status.changeStatus(u.id(), app, REJECTED, null, APPLIED))
			.isInstanceOf(ConflictException.class)
			.hasMessage("This application is now OA. Reload and try again.");
		assertThat(status.history(u.id(), app)).hasSize(3); // creation, APPLIED, OA
		// The message uses the status label, not the enum name.
		status.changeStatus(u.id(), app, INTERVIEW, null, OA);
		assertThatThrownBy(() -> status.changeStatus(u.id(), app, OFFER, null, OA))
			.isInstanceOf(ConflictException.class)
			.hasMessage("This application is now Interview. Reload and try again.");
	}

	@Test
	void repeatedManualClickIsConflictNotDuplicateRow() {
		TestUser u = testUsers.create();
		long app = create(u, APPLIED, now().minus(Duration.ofDays(3)));
		status.changeStatus(u.id(), app, OA, null, null);

		assertThatThrownBy(() -> status.changeStatus(u.id(), app, OA, null, null))
			.isInstanceOf(InvalidTransitionException.class);
		assertThat(status.history(u.id(), app).stream().filter(r -> r.newStatus() == OA)).hasSize(1);
	}

	@Test
	void automatedSameStatusIsNoOp() {
		TestUser u = testUsers.create();
		long app = create(u, APPLIED, now().minus(Duration.ofDays(3)));
		ApplicationDetails before = applications.get(u.id(), app);

		assertThat(status.applyAutomated(u.id(), app, APPLIED, EMAIL, null, 42L)).isEmpty();

		assertThat(status.history(u.id(), app)).hasSize(1);
		assertThat(applications.get(u.id(), app)).isEqualTo(before);
	}

	@Test
	void automatedChangeRecordsChangedByAndEmailId() {
		TestUser u = testUsers.create();
		long app = create(u, APPLIED, now().minus(Duration.ofDays(3)));
		Instant t = now().minus(Duration.ofHours(5));
		// A real row: status_history.inbound_email_id is a foreign key to inbound_emails (V3).
		long emailId = jdbc.sql("""
				INSERT INTO inbound_emails (user_id, message_id, from_address, received_at, fetched_at)
				VALUES (?, '<oa@mail>', 'jobs@acme.example', ?, ?) RETURNING id""")
			.params(u.id(), Timestamp.from(t), Timestamp.from(t))
			.query(Long.class)
			.single();

		Optional<StatusChangeView> view = status.applyAutomated(u.id(), app, OA, EMAIL, t, emailId);

		assertThat(view).isPresent();
		assertThat(view.get().changedBy()).isEqualTo(EMAIL);
		assertThat(view.get().occurredAt()).isEqualTo(t);
		assertThat(view.get().newStatus()).isEqualTo(OA);
		assertThat(status.history(u.id(), app).getLast()).isEqualTo(view.get());
		assertThat(jdbc.sql("SELECT inbound_email_id FROM status_history WHERE id = ?").param(view.get().id())
			.query(Long.class)
			.single()).isEqualTo(emailId);
		ApplicationDetails details = applications.get(u.id(), app);
		assertThat(details.status()).isEqualTo(OA);
		assertThat(details.lastStatusChangeAt()).isEqualTo(t);
	}

	@Test
	void automatedRejectsManualAndDisallowedMoves() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, null);
		assertThatThrownBy(() -> status.applyAutomated(u.id(), app, APPLIED, MANUAL, null, null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> status.applyAutomated(u.id(), app, INTERVIEW, EMAIL, null, null))
			.isInstanceOf(InvalidTransitionException.class);
		assertThat(historyCount(app)).isEqualTo(1);
	}

	@Test
	void undoRevertsLatestEffectiveChange() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, now().minus(Duration.ofDays(10)));
		Instant appliedAt = now().minus(Duration.ofDays(5));
		status.changeStatus(u.id(), app, APPLIED, appliedAt, SAVED);
		status.changeStatus(u.id(), app, OA, now().minus(Duration.ofDays(1)), APPLIED);

		ApplicationDetails afterFirstUndo = status.undoLastChange(u.id(), app);

		assertThat(afterFirstUndo.status()).isEqualTo(APPLIED);
		assertThat(afterFirstUndo.appliedAt()).isEqualTo(appliedAt);
		List<StatusChangeView> history = status.history(u.id(), app);
		assertThat(history).hasSize(4);
		StatusChangeView oaRow = history.get(2);
		StatusChangeView undoRow = history.get(3);
		assertThat(undoRow.undo()).isTrue();
		assertThat(undoRow.oldStatus()).isEqualTo(OA);
		assertThat(undoRow.newStatus()).isEqualTo(APPLIED);
		assertThat(undoRow.changedBy()).isEqualTo(MANUAL);
		assertThat(oaRow.revertedById()).isEqualTo(undoRow.id());
		assertThat(afterFirstUndo.lastStatusChangeAt()).isEqualTo(undoRow.occurredAt());

		ApplicationDetails afterSecondUndo = status.undoLastChange(u.id(), app);

		assertThat(afterSecondUndo.status()).isEqualTo(SAVED);
		assertThat(afterSecondUndo.appliedAt()).isNull();
		history = status.history(u.id(), app);
		assertThat(history).hasSize(5);
		assertThat(history.get(1).revertedById()).isEqualTo(history.get(4).id());
		assertThat(history.get(4).newStatus()).isEqualTo(SAVED);

		assertThatThrownBy(() -> status.undoLastChange(u.id(), app)).isInstanceOf(ConflictException.class)
			.hasMessage("Nothing to undo");
	}

	@Test
	void cannotUndoCreation() {
		TestUser u = testUsers.create();
		long app = create(u, APPLIED, null);
		assertThatThrownBy(() -> status.undoLastChange(u.id(), app)).isInstanceOf(ConflictException.class)
			.hasMessage("Nothing to undo");
		assertThat(historyCount(app)).isEqualTo(1);
	}

	@Test
	void correctionAllowsAnyStatus() {
		TestUser u = testUsers.create();
		long app = create(u, APPLIED, now().minus(Duration.ofDays(3)));
		status.changeStatus(u.id(), app, REJECTED, null, APPLIED);

		ApplicationDetails corrected = status.correctStatus(u.id(), app, INTERVIEW, null);

		assertThat(corrected.status()).isEqualTo(INTERVIEW);
		StatusChangeView row = status.history(u.id(), app).getLast();
		assertThat(row.correction()).isTrue();
		assertThat(row.changedBy()).isEqualTo(MANUAL);
		assertThat(row.oldStatus()).isEqualTo(REJECTED);
		assertThat(row.newStatus()).isEqualTo(INTERVIEW);

		assertThatThrownBy(() -> status.correctStatus(u.id(), app, INTERVIEW, null))
			.isInstanceOf(ConflictException.class);
	}

	@Test
	void occurredAtBeforePreviousChangeIsRejected() {
		TestUser u = testUsers.create();
		// 16:00 UTC is noon in New York (the test user's default timezone).
		long app = create(u, SAVED, Instant.parse("2026-10-01T16:00:00Z"));

		assertThatThrownBy(
				() -> status.changeStatus(u.id(), app, APPLIED, Instant.parse("2026-10-01T15:59:59Z"), SAVED))
			.isInstanceOf(BadRequestException.class)
			.hasMessage("The date can't be earlier than the previous change (Oct 1, 2026)");
		assertThatThrownBy(() -> status.correctStatus(u.id(), app, REJECTED, Instant.parse("2026-09-01T00:00:00Z")))
			.isInstanceOf(BadRequestException.class);
		assertThatThrownBy(
				() -> status.applyAutomated(u.id(), app, APPLIED, EMAIL, Instant.parse("2026-09-01T00:00:00Z"), null))
			.isInstanceOf(BadRequestException.class);
		assertThat(historyCount(app)).isEqualTo(1);

		// Equal to the previous change is fine.
		assertThat(status.changeStatus(u.id(), app, APPLIED, Instant.parse("2026-10-01T16:00:00Z"), SAVED).status())
			.isEqualTo(APPLIED);
	}

	@Test
	void occurredAtSlightlyInFutureWithinOneMinuteIsAccepted() {
		TestUser u = testUsers.create();
		long app = create(u, SAVED, null);
		Instant soon = now().plus(Duration.ofSeconds(30));
		assertThat(status.changeStatus(u.id(), app, APPLIED, soon, SAVED).appliedAt()).isEqualTo(soon);

		assertThatThrownBy(() -> status.changeStatus(u.id(), app, OA, now().plus(Duration.ofMinutes(5)), APPLIED))
			.isInstanceOf(BadRequestException.class);
		assertThat(historyCount(app)).isEqualTo(2);
	}

	@Test
	void otherUsersApplicationIsNotFound() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long app = create(owner, SAVED, null);
		assertThatThrownBy(() -> status.changeStatus(other.id(), app, APPLIED, null, null))
			.isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> status.undoLastChange(other.id(), app)).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> status.history(other.id(), app)).isInstanceOf(NotFoundException.class);
		assertThat(historyCount(app)).isEqualTo(1);
	}

}

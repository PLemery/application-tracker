package dev.parkerlemery.tracker.ingest;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.ChangedBy;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.applications.StatusChangeView;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
class InboxServiceTest {

	private static final Instant TRACKED_AT = Instant.parse("2026-11-01T12:00:00Z");

	private static final Instant SENT_AT = Instant.parse("2026-11-20T15:30:00Z");

	@Autowired
	InboxService inbox;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	TestUsers testUsers;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	@Test
	void acceptAppliesDetectedStatusDatedByEmail() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, app, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(app, REJECTED, null, null));

		assertThat(item.state()).isEqualTo(InboundEmailState.ACCEPTED);
		assertThat(item.applicationId()).isEqualTo(app);
		assertThat(item.applicationLabel()).isEqualTo("Lumora — Backend Engineer");
		assertThat(item.note()).isEqualTo("Accepted: Moved to Rejected");
		assertThat(applications.get(u, app).status()).isEqualTo(REJECTED);
		StatusChangeView change = last(statuses.history(u, app));
		assertThat(change.newStatus()).isEqualTo(REJECTED);
		assertThat(change.occurredAt()).isEqualTo(SENT_AT);
		assertThat(change.changedBy()).isEqualTo(ChangedBy.EMAIL);
		assertThat(change.inboundEmailId()).isEqualTo(email);
		InboundEmail stored = emails.findById(email).orElseThrow();
		assertThat(stored.getState()).isEqualTo(InboundEmailState.ACCEPTED);
		assertThat(stored.getApplicationId()).isEqualTo(app);
		assertThat(inbox.pendingCount(u)).isZero();
	}

	@Test
	void acceptCanOverrideStatus() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, app, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(app, INTERVIEW, null, null));

		assertThat(item.note()).isEqualTo("Accepted: Moved to Interview");
		assertThat(applications.get(u, app).status()).isEqualTo(INTERVIEW);
		assertThat(last(statuses.history(u, app)).occurredAt()).isEqualTo(SENT_AT);
	}

	@Test
	void acceptLinkOnlyChangesNothing() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.UNKNOWN, null, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(app, null, null, null));

		assertThat(item.state()).isEqualTo(InboundEmailState.ACCEPTED);
		assertThat(item.applicationId()).isEqualTo(app);
		assertThat(item.note()).isEqualTo("Accepted: Linked with no status change");
		assertThat(applications.get(u, app).status()).isEqualTo(APPLIED);
		assertThat(statuses.history(u, app)).hasSize(1);
		assertThat(inbox.forApplication(u, app)).extracting(LinkedEmailView::id).containsExactly(email);
	}

	@Test
	void acceptAtTheCurrentStatusOnlyLinks() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.APPLIED, app, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(app, APPLIED, null, null));

		assertThat(item.note()).isEqualTo("Accepted: Already Applied");
		assertThat(statuses.history(u, app)).hasSize(1);
	}

	@Test
	void acceptCreatesNewApplication() {
		long u = user();
		long email = pending(u, DetectedStatus.APPLIED, null, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(null, null, "Quillstone", "Data Engineer"));

		assertThat(item.state()).isEqualTo(InboundEmailState.ACCEPTED);
		assertThat(item.applicationId()).isNotNull();
		assertThat(item.applicationLabel()).isEqualTo("Quillstone — Data Engineer");
		assertThat(item.note()).isEqualTo("Accepted: Created application");
		ApplicationDetails created = applications.get(u, item.applicationId());
		assertThat(created.companyName()).isEqualTo("Quillstone");
		assertThat(created.title()).isEqualTo("Data Engineer");
		assertThat(created.status()).isEqualTo(APPLIED);
		assertThat(created.appliedAt()).isEqualTo(SENT_AT);
		StatusChangeView creation = statuses.history(u, item.applicationId()).getFirst();
		assertThat(creation.changedBy()).isEqualTo(ChangedBy.EMAIL);
		assertThat(creation.inboundEmailId()).isEqualTo(email);
	}

	@Test
	void acceptCreatesNewApplicationWithTheGivenStatus() {
		long u = user();
		long email = pending(u, DetectedStatus.INTERVIEW, null, null);

		InboxItem item = inbox.accept(u, email, new AcceptCommand(null, INTERVIEW, "Quillstone", "Data Engineer"));

		assertThat(applications.get(u, item.applicationId()).status()).isEqualTo(INTERVIEW);
	}

	@Test
	void acceptNeedsExactlyOneTarget() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.APPLIED, null, null);

		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(null, APPLIED, null, null)))
			.isInstanceOf(BadRequestException.class);
		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(null, APPLIED, "Quillstone", " ")))
			.isInstanceOf(BadRequestException.class);
		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(app, APPLIED, "Quillstone", "Data")))
			.isInstanceOf(BadRequestException.class);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void acceptInvalidTransitionIs409AndEmailStaysPending() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", SAVED);
		long email = pending(u, DetectedStatus.OFFER, app, null);

		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(app, ApplicationStatus.OFFER, null, null)))
			.isInstanceOf(ConflictException.class)
			.hasMessage("Can't move from Saved to Offer");

		InboundEmail stored = emails.findById(email).orElseThrow();
		assertThat(stored.getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(stored.getNote()).isEqualTo(EmailProcessor.NOTE_UNSURE);
		assertThat(applications.get(u, app).status()).isEqualTo(SAVED);
		assertThat(statuses.history(u, app)).hasSize(1);
	}

	@Test
	void acceptOlderThanLatestChangeIs400WithMessage() {
		long u = testUsers.create("UTC").id();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		statuses.changeStatus(u, app, OA, Instant.parse("2026-11-25T12:00:00Z"), null);
		long email = pending(u, DetectedStatus.REJECTED, app, null);

		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(app, REJECTED, null, null)))
			.isInstanceOf(BadRequestException.class)
			.hasMessage("This email is older than the application's latest change (Nov 25, 2026), so it can't "
					+ "change the status. Accept it with no status change instead.");

		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(applications.get(u, app).status()).isEqualTo(OA);
		assertThat(statuses.history(u, app)).hasSize(2);
		// Linking it still works.
		assertThat(inbox.accept(u, email, new AcceptCommand(app, null, null, null)).state())
			.isEqualTo(InboundEmailState.ACCEPTED);
	}

	@Test
	void doubleAcceptSecondIs409() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, app, null);
		inbox.accept(u, email, new AcceptCommand(app, REJECTED, null, null));

		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(app, null, null, null)))
			.isInstanceOf(ConflictException.class)
			.hasMessage("This email was already handled");
		assertThatThrownBy(() -> inbox.dismiss(u, email)).isInstanceOf(ConflictException.class)
			.hasMessage("This email was already handled");
		assertThat(statuses.history(u, app)).hasSize(2);
	}

	@Test
	void doubleAcceptRaceLoserIs409() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long otherApp = track(u, "Quillstone", "Data Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, app, null);
		TransactionTemplate outer = new TransactionTemplate(transactionManager);
		TransactionTemplate inner = new TransactionTemplate(transactionManager);
		inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

		// The loser reads the email while it is still pending, then the winner accepts and commits first.
		assertThatThrownBy(() -> outer.executeWithoutResult(status -> {
			assertThat(emails.findByIdAndUserId(email, u).orElseThrow().getState())
				.isEqualTo(InboundEmailState.PENDING_REVIEW);
			inner.executeWithoutResult(s -> inbox.accept(u, email, new AcceptCommand(app, REJECTED, null, null)));
			inbox.accept(u, email, new AcceptCommand(otherApp, INTERVIEW, null, null));
		})).isInstanceOf(ConflictException.class).hasMessage("This email was already handled");

		InboundEmail stored = emails.findById(email).orElseThrow();
		assertThat(stored.getState()).isEqualTo(InboundEmailState.ACCEPTED);
		assertThat(stored.getApplicationId()).isEqualTo(app);
		assertThat(applications.get(u, app).status()).isEqualTo(REJECTED);
		assertThat(applications.get(u, otherApp).status()).isEqualTo(APPLIED);
	}

	@Test
	void dismissThenReopen() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.UNKNOWN, app, null);

		inbox.dismiss(u, email);
		InboxItem dismissed = inbox.get(u, email);
		assertThat(dismissed.state()).isEqualTo(InboundEmailState.DISMISSED);
		assertThat(dismissed.note()).isEqualTo("Dismissed");
		assertThat(inbox.pending(u)).isEmpty();
		assertThat(inbox.handled(u, 10)).extracting(InboxItem::id).containsExactly(email);
		assertThat(applications.get(u, app).status()).isEqualTo(APPLIED);

		InboxItem reopened = inbox.reopen(u, email);
		assertThat(reopened.state()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(reopened.note()).isEqualTo("Reopened for review");
		assertThat(reopened.applicationId()).isEqualTo(app);
		assertThat(inbox.pending(u)).extracting(InboxItem::id).containsExactly(email);
		assertThat(inbox.pendingCount(u)).isEqualTo(1);
		assertThat(inbox.handled(u, 10)).isEmpty();

		// Reopened, it can be accepted like any pending email.
		assertThat(inbox.accept(u, email, new AcceptCommand(app, REJECTED, null, null)).state())
			.isEqualTo(InboundEmailState.ACCEPTED);
	}

	@Test
	void reopenWorksFromLinkedAndIgnoredButNotFromPendingOrAccepted() {
		long u = user();
		long linked = withState(u, InboundEmailState.LINKED);
		long ignored = withState(u, InboundEmailState.IGNORED);
		long autoApplied = withState(u, InboundEmailState.AUTO_APPLIED);
		long pending = pending(u, DetectedStatus.UNKNOWN, null, null);

		assertThat(inbox.reopen(u, linked).state()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(inbox.reopen(u, ignored).state()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThatThrownBy(() -> inbox.reopen(u, autoApplied)).isInstanceOf(ConflictException.class);
		assertThatThrownBy(() -> inbox.reopen(u, pending)).isInstanceOf(ConflictException.class);
	}

	@Test
	void pendingIsOldestFirstAndHandledNewestProcessedFirst() {
		long u = user();
		long newer = pending(u, Instant.parse("2026-11-22T10:00:00Z"), DetectedStatus.UNKNOWN, null, null);
		long older = pending(u, Instant.parse("2026-11-21T10:00:00Z"), DetectedStatus.UNKNOWN, null, null);
		long received = emails.saveAndFlush(new InboundEmail(u, message(SENT_AT), clock.instant())).getId();
		long ignored = withState(u, InboundEmailState.IGNORED);

		assertThat(inbox.pending(u)).extracting(InboxItem::id).containsExactly(older, newer);
		assertThat(inbox.pendingCount(u)).isEqualTo(2);

		inbox.dismiss(u, older);
		assertThat(inbox.handled(u, 10)).extracting(InboxItem::id).containsExactly(older, ignored)
			.doesNotContain(received, newer);
		assertThat(inbox.handled(u, 1)).extracting(InboxItem::id).containsExactly(older);
	}

	@Test
	void candidatesExcludeDeletedApplications() {
		long u = user();
		long kept = track(u, "Lumora", "Backend Engineer", APPLIED);
		long deleted = track(u, "Lumora", "Platform Engineer", INTERVIEW);
		long otherUsersApp = track(user(), "Lumora", "Data Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, null, new Long[] { kept, deleted, otherUsersApp });

		applications.delete(u, deleted);

		InboxItem item = inbox.get(u, email);
		assertThat(item.candidates()).containsExactly(
				new InboxItem.CandidateView(kept, "Lumora — Backend Engineer", APPLIED));
		assertThat(inbox.pending(u).getFirst().candidates()).hasSize(1);
	}

	@Test
	void otherUsersEmailIs404() {
		long owner = user();
		long other = user();
		long app = track(owner, "Lumora", "Backend Engineer", APPLIED);
		long email = pending(owner, DetectedStatus.REJECTED, app, null);

		assertThatThrownBy(() -> inbox.get(other, email)).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.accept(other, email, new AcceptCommand(null, null, "A", "B")))
			.isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.dismiss(other, email)).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.reopen(other, email)).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.forApplication(other, app)).isInstanceOf(NotFoundException.class);
		assertThat(inbox.pending(other)).isEmpty();
		assertThat(inbox.pendingCount(other)).isZero();
	}

	@Test
	void otherUsersApplicationIdInAcceptIs404() {
		long u = user();
		long othersApp = track(user(), "Lumora", "Backend Engineer", APPLIED);
		long email = pending(u, DetectedStatus.REJECTED, null, null);

		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(othersApp, REJECTED, null, null)))
			.isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> inbox.accept(u, email, new AcceptCommand(othersApp, null, null, null)))
			.isInstanceOf(NotFoundException.class);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void forApplicationListsLinkedEmailsOldestFirst() {
		long u = user();
		long app = track(u, "Lumora", "Backend Engineer", APPLIED);
		long second = pending(u, Instant.parse("2026-11-22T10:00:00Z"), DetectedStatus.UNKNOWN, app, null);
		long first = pending(u, Instant.parse("2026-11-21T10:00:00Z"), DetectedStatus.UNKNOWN, app, null);
		pending(u, DetectedStatus.UNKNOWN, null, null);

		List<LinkedEmailView> linked = inbox.forApplication(u, app);
		assertThat(linked).extracting(LinkedEmailView::id).containsExactly(first, second);
		assertThat(linked.getFirst().state()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(linked.getFirst().subject()).isEqualTo("Your application");
	}

	private long user() {
		return testUsers.create().id();
	}

	private long track(long userId, String company, String title, ApplicationStatus status) {
		return applications.create(userId, new CreateApplicationCommand(company, title, null, null, null, null, null,
				null, null, null, null, null, status, TRACKED_AT)).id();
	}

	private long pending(long userId, DetectedStatus detected, Long appId, Long[] candidates) {
		return pending(userId, SENT_AT, detected, appId, candidates);
	}

	private long pending(long userId, Instant sentAt, DetectedStatus detected, Long appId, Long[] candidates) {
		InboundEmail e = new InboundEmail(userId, message(sentAt), clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, detected, new BigDecimal("0.85"), "test-rule", "Lumora",
				"Backend Engineer", appId, candidates, EmailProcessor.NOTE_UNSURE, clock.instant());
		return emails.saveAndFlush(e).getId();
	}

	private long withState(long userId, InboundEmailState state) {
		InboundEmail e = new InboundEmail(userId, message(SENT_AT), clock.instant());
		e.recordOutcome(state, DetectedStatus.IGNORE, new BigDecimal("0.95"), "test-rule", null, null, null, null,
				"Not a status update", clock.instant());
		return emails.saveAndFlush(e).getId();
	}

	private static EmailMessage message(Instant sentAt) {
		return new EmailMessage("<" + UUID.randomUUID() + "@test.local>", "jobs@lumora.example", "Lumora Recruiting",
				"Your application", sentAt, "Thanks for your interest.", false);
	}

	private static StatusChangeView last(List<StatusChangeView> history) {
		return history.getLast();
	}

}

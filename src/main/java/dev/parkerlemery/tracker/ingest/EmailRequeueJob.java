package dev.parkerlemery.tracker.ingest;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.jobs.TriggeredJob;

/**
 * {@code email-requeue}: sends every owner email still waiting for review ({@code PENDING_REVIEW}: the user has
 * not accepted or dismissed it) back to {@code RECEIVED}, so the next {@code email-check} runs it through the
 * (tuned) rules again. An email the user reopened ({@code reopened_at} set) stays: it waits for the user, not the
 * rules. Returns how many were requeued.
 */
@Component
class EmailRequeueJob implements TriggeredJob {

	private final InboundEmailRepository emails;

	private final MailOwner owner;

	private final TransactionTemplate tx;

	EmailRequeueJob(InboundEmailRepository emails, MailOwner owner, PlatformTransactionManager transactionManager) {
		this.emails = emails;
		this.owner = owner;
		this.tx = new TransactionTemplate(transactionManager);
	}

	@Override
	public String name() {
		return "email-requeue";
	}

	@Override
	public int run() {
		return requeue(owner.requireId());
	}

	int requeue(long userId) {
		Integer count = tx.execute(status -> {
			// An unreadable placeholder has no body to classify: requeuing it would only lose its note.
			List<InboundEmail> pending = emails
				.findByUserIdAndStateAndReopenedAtIsNull(userId, InboundEmailState.PENDING_REVIEW)
				.stream()
				.filter(e -> !EmailCheckJob.NOTE_UNREADABLE.equals(e.getNote()))
				.toList();
			pending.forEach(InboundEmail::requeue);
			emails.saveAllAndFlush(pending);
			return pending.size();
		});
		return count == null ? 0 : count;
	}

}

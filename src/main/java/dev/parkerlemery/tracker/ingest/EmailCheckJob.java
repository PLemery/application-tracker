package dev.parkerlemery.tracker.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.jobs.TriggeredJob;

/**
 * {@code email-check}: reads the next batch from the mailbox, stores it, and once the folder has been read to
 * the end processes the owner's {@code RECEIVED} emails oldest first. Processing waits for a complete fetch so
 * that a backfill read in UID order (not date order) is still applied in date order. Returns the messages read
 * (including unreadable ones) plus the emails processed, so 0 means there was nothing left to do.
 */
@Component
class EmailCheckJob implements TriggeredJob {

	static final String NAME = "email-check";

	static final String NOTE_UNREADABLE = "Couldn't read this email";

	/** The longest exception message logged or stored in a note. */
	static final int MAX_REASON_CHARS = 200;

	private static final Logger log = LoggerFactory.getLogger(EmailCheckJob.class);

	private final EmailSource source;

	private final MailSyncStateRepository syncState;

	private final InboundEmailRepository emails;

	private final EmailProcessor processor;

	private final MailOwner owner;

	private final AppProperties.Mail mail;

	private final TransactionTemplate tx;

	private final Clock clock;

	@Autowired
	EmailCheckJob(EmailSource source, MailSyncStateRepository syncState, InboundEmailRepository emails,
			EmailProcessor processor, MailOwner owner, AppProperties properties,
			PlatformTransactionManager transactionManager, Clock clock) {
		this(source, syncState, emails, processor, owner, properties.mail(), transactionManager, clock);
	}

	EmailCheckJob(EmailSource source, MailSyncStateRepository syncState, InboundEmailRepository emails,
			EmailProcessor processor, MailOwner owner, AppProperties.Mail mail,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.source = source;
		this.syncState = syncState;
		this.emails = emails;
		this.processor = processor;
		this.owner = owner;
		this.mail = mail;
		this.tx = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public int run() {
		if (mail == null || !mail.enabled()) {
			return 0;
		}
		long userId = owner.requireId();
		FetchResult batch = fetch(userId);
		int read = batch.messages().size() + batch.skipped();
		int processed = batch.complete() ? process(userId) : 0;
		log.info("Email check: read {} messages ({} unreadable, stored for review), fetch {}, processed {}", read,
				batch.skipped(), batch.complete() ? "complete" : "not complete", processed);
		return read + processed;
	}

	/** Reads one batch, then stores its messages and the new cursor in one transaction. */
	private FetchResult fetch(long userId) {
		String key = source.sourceKey();
		SyncCursor cursor = syncState.load(key).orElse(SyncCursor.START);
		FetchResult batch = source.fetch(cursor, mail.since(), mail.fetchBatch());
		if (batch.skipped() > 0) {
			if (batch.messages().isEmpty()) {
				log.error("All {} messages in the batch could not be read; the cursor moved past them",
						batch.skipped());
			}
			else {
				log.warn("{} of {} messages in the batch could not be read; stored for review", batch.skipped(),
						batch.skipped() + batch.messages().size());
			}
		}
		Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
		tx.executeWithoutResult(status -> {
			for (EmailMessage message : batch.messages()) {
				emails.insertIfAbsent(userId, message, now);
			}
			// Ruling M2-R18: an unreadable message reaches review instead of being dropped.
			for (EmailMessage placeholder : batch.unreadable()) {
				emails.insertUnreadableIfAbsent(userId, placeholder, now, NOTE_UNREADABLE);
			}
			syncState.save(key, batch.next(), now);
		});
		return batch;
	}

	/**
	 * Processes up to {@code processBatch} emails, each in its own transaction. One that fails is rolled back
	 * and sent to review, and the rest still run.
	 */
	private int process(long userId) {
		List<Long> ids = emails.findReceivedIds(userId, mail.processBatch());
		for (long id : ids) {
			try {
				processor.process(id);
			}
			catch (RuntimeException ex) {
				// The exception type and the first MAX_REASON_CHARS of its message. The message can quote the email
				// (a parse or constraint error, say), so it is truncated, but some content may still appear.
				log.warn("Email {} could not be processed automatically; sent to review ({}: {})", id,
						ex.getClass().getSimpleName(), truncatedMessage(ex));
				processor.markFailed(id, reason(ex));
			}
		}
		return ids.size();
	}

	private static String reason(RuntimeException ex) {
		String message = truncatedMessage(ex);
		return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
	}

	private static String truncatedMessage(RuntimeException ex) {
		String message = ex.getMessage();
		return message == null ? null : MimeMessages.truncate(message, MAX_REASON_CHARS);
	}

}

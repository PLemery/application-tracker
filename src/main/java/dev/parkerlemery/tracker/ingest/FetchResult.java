package dev.parkerlemery.tracker.ingest;

import java.util.List;

/**
 * One batch read from the mailbox, in UID order. {@code next} is the cursor to pass to the next
 * fetch; {@code complete} is true when no matching message with a UID above {@code next.lastUid()}
 * remains. {@code skipped} counts the messages in the batch that could not be read (the cursor still
 * moved past them); {@code unreadable} holds a placeholder for each of them (whatever headers could be
 * read, no body), stored for review so an unreadable email is never silently lost.
 */
public record FetchResult(List<EmailMessage> messages, SyncCursor next, boolean complete, int skipped,
		List<EmailMessage> unreadable) {

	public FetchResult {
		messages = List.copyOf(messages);
		unreadable = List.copyOf(unreadable);
		if (skipped < 0) {
			throw new IllegalArgumentException("skipped must not be negative");
		}
	}

	/** A batch with {@code skipped} unreadable messages and no placeholders for them. */
	public FetchResult(List<EmailMessage> messages, SyncCursor next, boolean complete, int skipped) {
		this(messages, next, complete, skipped, List.of());
	}

	/** A batch in which every message was read. */
	public FetchResult(List<EmailMessage> messages, SyncCursor next, boolean complete) {
		this(messages, next, complete, 0);
	}

}

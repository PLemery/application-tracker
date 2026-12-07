package dev.parkerlemery.tracker.ingest;

import java.util.List;

/**
 * One batch read from the mailbox, in UID order. {@code next} is the cursor to pass to the next
 * fetch; {@code complete} is true when no matching message with a UID above {@code next.lastUid()}
 * remains.
 */
public record FetchResult(List<EmailMessage> messages, SyncCursor next, boolean complete) {

	public FetchResult {
		messages = List.copyOf(messages);
	}

}

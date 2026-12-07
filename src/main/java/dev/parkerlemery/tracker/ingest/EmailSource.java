package dev.parkerlemery.tracker.ingest;

import java.time.LocalDate;

/** A mailbox folder read in batches with a resumable cursor. Never changes the mailbox. */
public interface EmailSource {

	/**
	 * Up to {@code limit} messages after {@code cursor} that arrived on or after {@code since}, in UID
	 * order. A message that cannot be read is skipped, but the cursor still moves past it.
	 */
	FetchResult fetch(SyncCursor cursor, LocalDate since, int limit);

	/** Identifies the mailbox and folder, so a cursor is stored per source. */
	String sourceKey();

}

package dev.parkerlemery.tracker.ingest;

/**
 * Where reading a folder stopped: the folder's IMAP {@code UIDVALIDITY} and the highest UID already
 * read. UIDs are only comparable within one {@code UIDVALIDITY}; when it changes, reading restarts.
 */
public record SyncCursor(long uidValidity, long lastUid) {

	/** Nothing read yet. */
	public static final SyncCursor START = new SyncCursor(0, 0);

}

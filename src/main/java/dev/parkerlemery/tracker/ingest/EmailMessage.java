package dev.parkerlemery.tracker.ingest;

import java.time.Instant;

/**
 * One email as read from the mailbox, reduced to what is stored. Its producer lowercases
 * {@code fromAddress} and never leaves {@code subject} or {@code bodyText} null. All of it is
 * untrusted input: anyone can send mail that lands in the folder.
 */
public record EmailMessage(String messageId, String fromAddress, String fromName, String subject, Instant sentAt,
		String bodyText) {
}

package dev.parkerlemery.tracker.ingest;

import java.time.Instant;

/**
 * One email as read from the mailbox, reduced to what is stored. Its producer lowercases
 * {@code fromAddress} and never leaves {@code subject} or {@code bodyText} null. {@code bulk} is
 * whether it was sent as bulk mail (list headers), a hint that it is a posting or newsletter. All of
 * it is untrusted input: anyone can send mail that lands in the folder.
 */
public record EmailMessage(String messageId, String fromAddress, String fromName, String subject, Instant sentAt,
		String bodyText, boolean bulk) {

	/** A message that was not sent as bulk mail. */
	public EmailMessage(String messageId, String fromAddress, String fromName, String subject, Instant sentAt,
			String bodyText) {
		this(messageId, fromAddress, fromName, subject, sentAt, bodyText, false);
	}

}

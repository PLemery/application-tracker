package dev.parkerlemery.tracker.ingest;

import java.time.Instant;

/** A sender rule as the inbox shows it. {@code fromName} is {@code ""} when the email had no display name. */
public record SenderRuleView(long id, String fromAddress, String fromName, SenderRuleAction action,
		Instant createdAt) {
}

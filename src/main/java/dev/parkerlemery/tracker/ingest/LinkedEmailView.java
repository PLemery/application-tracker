package dev.parkerlemery.tracker.ingest;

import java.time.Instant;

/** An email linked to an application, for that application's page. */
public record LinkedEmailView(long id, Instant receivedAt, String subject, InboundEmailState state, String note) {
}

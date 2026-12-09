package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
class EmailRequeueJobTest {

	@Autowired
	EmailRequeueJob job;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	InboxService inbox;

	@Autowired
	Clock clock;

	@Test
	void requeuesUntouchedPendingOnly() {
		long u = testUsers.create().id();
		long other = testUsers.create().id();
		long pending1 = store(u, "<p1@mail>", InboundEmailState.PENDING_REVIEW);
		long pending2 = store(u, "<p2@mail>", InboundEmailState.PENDING_REVIEW);
		long accepted = store(u, "<a@mail>", InboundEmailState.ACCEPTED);
		long dismissed = store(u, "<d@mail>", InboundEmailState.DISMISSED);
		long auto = store(u, "<auto@mail>", InboundEmailState.AUTO_APPLIED);
		long othersPending = store(other, "<o@mail>", InboundEmailState.PENDING_REVIEW);
		// The user sent this one back to review: it waits for them, not for the rules.
		long reopened = store(u, "<r@mail>", InboundEmailState.IGNORED);
		inbox.reopen(u, reopened);
		// The marker is durable: a note edit can't lose it.
		jdbc.sql("UPDATE inbound_emails SET note = 'Not sure what this email means' WHERE id = ?")
			.param(reopened)
			.update();

		int count = job.requeue(u);

		assertThat(job.name()).isEqualTo("email-requeue");
		assertThat(count).isEqualTo(2);
		assertThat(states(u)).containsExactlyInAnyOrderEntriesOf(Map.of(pending1, InboundEmailState.RECEIVED,
				pending2, InboundEmailState.RECEIVED, accepted, InboundEmailState.ACCEPTED, dismissed,
				InboundEmailState.DISMISSED, auto, InboundEmailState.AUTO_APPLIED, reopened,
				InboundEmailState.PENDING_REVIEW));
		assertThat(jdbc.sql("SELECT reopened_at FROM inbound_emails WHERE id = ?")
			.param(reopened)
			.query(java.sql.Timestamp.class)
			.single()).isNotNull();
		InboundEmail requeued = emails.findByIdAndUserId(pending1, u).orElseThrow();
		assertThat(requeued.getNote()).isNull();
		assertThat(requeued.getProcessedAt()).isNull();
		assertThat(requeued.getDetectedStatus()).isNull();
		assertThat(states(other)).containsEntry(othersPending, InboundEmailState.PENDING_REVIEW);
	}

	/** An unreadable placeholder has no body to classify: requeuing it would only lose its note. */
	@Test
	void unreadablePlaceholderIsNotRequeued() {
		long u = testUsers.create().id();
		long pending = store(u, "<p@mail>", InboundEmailState.PENDING_REVIEW);
		EmailMessage placeholder = new EmailMessage("<unreadable-7-9@imap>", "jobs@acme.example", "Acme", "Hello",
				Instant.parse("2026-12-01T10:00:00Z"), "", false);
		assertThat(emails.insertUnreadableIfAbsent(u, placeholder, clock.instant(), EmailCheckJob.NOTE_UNREADABLE))
			.isTrue();
		long unreadable = jdbc.sql("SELECT id FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.params(u, placeholder.messageId())
			.query(Long.class)
			.single();

		assertThat(job.requeue(u)).isEqualTo(1);

		assertThat(states(u)).containsExactlyInAnyOrderEntriesOf(
				Map.of(pending, InboundEmailState.RECEIVED, unreadable, InboundEmailState.PENDING_REVIEW));
		assertThat(emails.findByIdAndUserId(unreadable, u).orElseThrow().getNote())
			.isEqualTo("Couldn't read this email");
	}

	private long store(long userId, String messageId, InboundEmailState state) {
		EmailMessage m = new EmailMessage(messageId, "jobs@acme.example", "Acme", "Subject " + messageId,
				Instant.parse("2026-12-01T10:00:00Z"), "Body", false);
		emails.insertIfAbsent(userId, m, clock.instant());
		long id = jdbc.sql("SELECT id FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.params(userId, messageId)
			.query(Long.class)
			.single();
		jdbc.sql("UPDATE inbound_emails SET state = ?, detected_status = 'APPLIED', confidence = 0.5, note = 'n', "
				+ "processed_at = now() WHERE id = ?").params(state.name(), id).update();
		return id;
	}

	private Map<Long, InboundEmailState> states(long userId) {
		return jdbc.sql("SELECT id, state FROM inbound_emails WHERE user_id = ?")
			.param(userId)
			.query((rs, i) -> Map.entry(rs.getLong(1), InboundEmailState.valueOf(rs.getString(2))))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

}

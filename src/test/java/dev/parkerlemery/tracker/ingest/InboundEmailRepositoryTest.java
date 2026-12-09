package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;

/** The entity mapping and the hand-written queries of {@link InboundEmailRepository}. */
@IntegrationTest
class InboundEmailRepositoryTest {

	private static final Instant FETCHED = Instant.parse("2026-12-06T12:00:00Z");

	@Autowired
	InboundEmailRepository repository;

	@Autowired
	JdbcClient jdbc;

	@Test
	void insertIfAbsentInsertsOnceAndMapsTheMessage() {
		long u = user();
		EmailMessage m = message("<one@mail>", Instant.parse("2026-12-05T09:30:00Z"));

		assertThat(repository.insertIfAbsent(u, m, FETCHED)).isTrue();
		assertThat(repository.insertIfAbsent(u, m, FETCHED)).isFalse();

		long id = repository.findReceivedIds(u, 10).getFirst();
		InboundEmail e = repository.findByIdAndUserId(id, u).orElseThrow();
		assertThat(e.getUserId()).isEqualTo(u);
		assertThat(e.getMessageId()).isEqualTo("<one@mail>");
		assertThat(e.getFromAddress()).isEqualTo("jobs@acme.example");
		assertThat(e.getFromName()).isEqualTo("Acme Recruiting");
		assertThat(e.getSubject()).isEqualTo("Thanks for applying");
		assertThat(e.getBodyText()).isEqualTo("We received your application.");
		assertThat(e.getReceivedAt()).isEqualTo(Instant.parse("2026-12-05T09:30:00Z"));
		assertThat(e.getFetchedAt()).isEqualTo(FETCHED);
		assertThat(e.getState()).isEqualTo(InboundEmailState.RECEIVED);
		assertThat(repository.findByIdAndUserId(id, user())).isEmpty();
	}

	@Test
	void insertIfAbsentAcceptsNullFromNameAndNullSentAt() {
		long u = user();
		EmailMessage m = new EmailMessage("<nulls@mail>", "jobs@acme.example", null, "Thanks for applying", null,
				"We received your application.");

		assertThat(repository.insertIfAbsent(u, m, FETCHED)).isTrue();

		var row = jdbc.sql("SELECT from_name, received_at FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.param(u)
			.param("<nulls@mail>")
			.query((rs, i) -> new Object[] { rs.getString("from_name"), rs.getTimestamp("received_at").toInstant() })
			.single();
		assertThat(row[0]).isNull();
		assertThat(row[1]).isEqualTo(FETCHED);
	}

	@Test
	void insertIfAbsentStoresBulkFlag() {
		long u = user();
		EmailMessage bulk = new EmailMessage("<bulk@mail>", "alerts@jobs.example", "Job Alerts", "New jobs for you",
				FETCHED, "25 new jobs.", true);
		EmailMessage personal = message("<personal@mail>", FETCHED);

		assertThat(repository.insertIfAbsent(u, bulk, FETCHED)).isTrue();
		assertThat(repository.insertIfAbsent(u, personal, FETCHED)).isTrue();

		assertThat(personal.bulk()).isFalse();
		assertThat(jdbc.sql("SELECT is_bulk FROM inbound_emails WHERE user_id = ? AND message_id = ?")
			.param(u)
			.param("<bulk@mail>")
			.query(Boolean.class)
			.single()).isTrue();
		var byMessage = repository.findReceivedIds(u, 10)
			.stream()
			.map(id -> repository.findByIdAndUserId(id, u).orElseThrow())
			.collect(Collectors.toMap(InboundEmail::getMessageId, InboundEmail::isBulk));
		assertThat(byMessage).containsEntry("<bulk@mail>", true).containsEntry("<personal@mail>", false);
		EmailMessage saved = new EmailMessage("<saved-bulk@mail>", "alerts@jobs.example", null, "More jobs", FETCHED,
				"", true);
		long savedId = repository.saveAndFlush(new InboundEmail(u, saved, FETCHED)).getId();
		assertThat(repository.findById(savedId).orElseThrow().isBulk()).isTrue();
	}

	@Test
	void findReceivedIdsIsOldestFirstAndOnlyReceived() {
		long u = user();
		InboundEmail newer = repository.save(new InboundEmail(u, message("<n@mail>", FETCHED.minusSeconds(60)), FETCHED));
		InboundEmail older = repository.save(new InboundEmail(u, message("<o@mail>", FETCHED.minusSeconds(600)), FETCHED));
		InboundEmail done = new InboundEmail(u, message("<d@mail>", FETCHED.minusSeconds(900)), FETCHED);
		done.recordOutcome(InboundEmailState.IGNORED, DetectedStatus.IGNORE, new BigDecimal("0.95"), "newsletter",
				null, null, null, null, "Not a status email", FETCHED);
		repository.save(done);

		assertThat(repository.findReceivedIds(u, 10)).containsExactly(older.getId(), newer.getId());
		assertThat(repository.findReceivedIds(u, 1)).containsExactly(older.getId());
		assertThat(repository.countByUserIdAndState(u, InboundEmailState.RECEIVED)).isEqualTo(2);
		assertThat(repository.countByUserIdAndState(u, InboundEmailState.IGNORED)).isEqualTo(1);
	}

	@Test
	void outcomeRoundTripsAndRequeueClearsIt() {
		long u = user();
		InboundEmail e = repository.save(new InboundEmail(u, message("<r@mail>", FETCHED), FETCHED));
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.INTERVIEW, new BigDecimal("0.72"), "interview",
				"Acme", "Engineer", null, new Long[] { 3L, 5L }, "Two possible matches", FETCHED);
		repository.saveAndFlush(e);

		InboundEmail read = repository.findById(e.getId()).orElseThrow();
		assertThat(read.getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(read.getDetectedStatus()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(read.getConfidence()).isEqualByComparingTo("0.72");
		assertThat(read.getRule()).isEqualTo("interview");
		assertThat(read.getExtractedCompany()).isEqualTo("Acme");
		assertThat(read.getExtractedTitle()).isEqualTo("Engineer");
		assertThat(read.getCandidateIds()).containsExactly(3L, 5L);
		assertThat(read.getNote()).isEqualTo("Two possible matches");
		assertThat(read.getProcessedAt()).isEqualTo(FETCHED);

		read.requeue();
		repository.saveAndFlush(read);
		InboundEmail again = repository.findById(e.getId()).orElseThrow();
		assertThat(again.getState()).isEqualTo(InboundEmailState.RECEIVED);
		assertThat(again.getDetectedStatus()).isNull();
		assertThat(again.getConfidence()).isNull();
		assertThat(again.getCandidateIds()).isNull();
		assertThat(again.getNote()).isNull();
		assertThat(again.getProcessedAt()).isNull();
	}

	@Test
	void detectedStatusMapsToApplicationStatus() {
		assertThat(DetectedStatus.OA.toStatus()).hasValue(ApplicationStatus.OA);
		assertThat(DetectedStatus.REJECTED.toStatus())
			.hasValue(ApplicationStatus.REJECTED);
		assertThat(DetectedStatus.IGNORE.toStatus()).isEmpty();
		assertThat(DetectedStatus.UNKNOWN.toStatus()).isEmpty();
	}

	private static EmailMessage message(String messageId, Instant sentAt) {
		return new EmailMessage(messageId, "jobs@acme.example", "Acme Recruiting", "Thanks for applying", sentAt,
				"We received your application.");
	}

	private long user() {
		return jdbc.sql("""
				INSERT INTO users (email, password_hash, timezone)
				VALUES (?, 'x', 'America/New_York') RETURNING id""")
			.param("inbound-repo-" + UUID.randomUUID() + "@example.com")
			.query(Long.class)
			.single();
	}

}

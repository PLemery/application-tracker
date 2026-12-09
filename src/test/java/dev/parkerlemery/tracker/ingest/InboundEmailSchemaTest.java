package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;

/** Constraints of {@code inbound_emails} (V3), exercised with plain SQL. */
@IntegrationTest
class InboundEmailSchemaTest {

	private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-06T12:00:00Z");

	@Autowired
	JdbcClient jdbc;

	@Test
	void sameMessageIdTwiceForOneUserIsRejected() {
		long u = user();
		insertEmail(u, "<a@mail>", null);
		assertThatThrownBy(() -> insertEmail(u, "<a@mail>", null)).isInstanceOf(DuplicateKeyException.class);
	}

	@Test
	void sameMessageIdForTwoUsersIsAllowed() {
		insertEmail(user(), "<shared@mail>", null);
		insertEmail(user(), "<shared@mail>", null);
	}

	@Test
	void deletingApplicationKeepsEmailWithNullApplicationId() {
		long u = user();
		long app = insertApplication(u);
		long email = insertEmail(u, "<b@mail>", app);

		jdbc.sql("DELETE FROM applications WHERE id = ?").param(app).update();

		Map<String, Object> row = jdbc.sql("SELECT user_id, application_id FROM inbound_emails WHERE id = ?")
			.param(email)
			.query()
			.singleRow();
		assertThat(row.get("application_id")).isNull();
		assertThat(row.get("user_id")).isEqualTo(u);
	}

	@Test
	void linkingAnotherUsersApplicationIsRejected() {
		long a = user(), b = user();
		long bApp = insertApplication(b);
		assertThatThrownBy(() -> insertEmail(a, "<c@mail>", bApp))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void historyRowCanReferenceEmailAndDeletingApplicationStillWorks() {
		long u = user();
		long app = insertApplication(u);
		long email = insertEmail(u, "<d@mail>", app);
		jdbc.sql("""
				INSERT INTO status_history (application_id, old_status, new_status, occurred_at, changed_by,
				                            inbound_email_id)
				VALUES (?, 'SAVED', 'APPLIED', ?, 'EMAIL', ?)""")
			.params(app, NOW, email)
			.update();
		assertThatThrownBy(() -> jdbc.sql("""
				INSERT INTO status_history (application_id, new_status, occurred_at, changed_by, inbound_email_id)
				VALUES (?, 'APPLIED', ?, 'EMAIL', ?)""").params(app, NOW, Long.MAX_VALUE).update())
			.isInstanceOf(DataIntegrityViolationException.class);

		jdbc.sql("DELETE FROM applications WHERE id = ?").param(app).update();

		assertThat(jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?")
			.param(app)
			.query(Long.class)
			.single()).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM inbound_emails WHERE id = ?").param(email).query(Long.class).single())
			.isEqualTo(1L);
	}

	private long user() {
		return jdbc.sql("""
				INSERT INTO users (email, password_hash, timezone)
				VALUES (?, 'x', 'America/New_York') RETURNING id""")
			.param("inbound-" + UUID.randomUUID() + "@example.com")
			.query(Long.class)
			.single();
	}

	private long insertApplication(long userId) {
		long company = jdbc.sql("INSERT INTO companies (user_id, name) VALUES (?, ?) RETURNING id")
			.params(userId, "Acme " + UUID.randomUUID())
			.query(Long.class)
			.single();
		return jdbc.sql("""
				INSERT INTO applications (user_id, company_id, title, status, last_status_change_at)
				VALUES (?, ?, 'Engineer', 'SAVED', ?) RETURNING id""")
			.params(userId, company, NOW)
			.query(Long.class)
			.single();
	}

	private long insertEmail(long userId, String messageId, Long applicationId) {
		return jdbc.sql("""
				INSERT INTO inbound_emails (user_id, message_id, from_address, received_at, fetched_at, application_id)
				VALUES (?, ?, 'jobs@acme.example', ?, ?, ?) RETURNING id""")
			.params(userId, messageId, NOW, NOW, applicationId)
			.query(Long.class)
			.single();
	}

}

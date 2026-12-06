package dev.parkerlemery.tracker;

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

@IntegrationTest
class SchemaTest {

	private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-30T12:00:00Z");

	@Autowired
	JdbcClient jdbc;

	@Test
	void companyNamesAreUniquePerUserIgnoringCase() {
		long u = user();
		insertCompany(u, "Stripe");
		assertThatThrownBy(() -> insertCompany(u, "stripe")).isInstanceOf(DuplicateKeyException.class);
		insertCompany(user(), "Stripe"); // another user may reuse it
	}

	@Test
	void applicationCannotPointAtAnotherUsersCompanyOrResume() {
		long a = user(), b = user();
		long bCompany = insertCompany(b, "Acme");
		assertThatThrownBy(() -> insertApplication(a, bCompany, null))
			.isInstanceOf(DataIntegrityViolationException.class);
		long bResume = insertResume(b, "v1");
		long aCompany = insertCompany(a, "Acme");
		assertThatThrownBy(() -> insertApplication(a, aCompany, bResume))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void deletingAResumeUnlinksApplicationsButKeepsThem() {
		long u = user();
		long resume = insertResume(u, "v1");
		long app = insertApplication(u, insertCompany(u, "Acme"), resume);

		jdbc.sql("DELETE FROM resumes WHERE id = ?").param(resume).update();

		Map<String, Object> row = jdbc.sql("SELECT user_id, resume_id FROM applications WHERE id = ?")
			.param(app)
			.query()
			.singleRow();
		assertThat(row.get("resume_id")).isNull();
		assertThat(row.get("user_id")).isEqualTo(u);
	}

	@Test
	void rejectsUnknownStatusAndInvertedSalaryRange() {
		long u = user();
		long company = insertCompany(u, "Acme");
		assertThatThrownBy(() -> jdbc.sql("""
				INSERT INTO applications (user_id, company_id, title, status, last_status_change_at)
				VALUES (?, ?, 'Engineer', 'HIRED', ?)""")
			.params(u, company, NOW)
			.update()).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.sql("""
				INSERT INTO applications (user_id, company_id, title, status, salary_min, salary_max,
				                          last_status_change_at)
				VALUES (?, ?, 'Engineer', 'SAVED', 200000, 100000, ?)""")
			.params(u, company, NOW)
			.update()).isInstanceOf(DataIntegrityViolationException.class);
		long app = insertApplication(u, company, null);
		assertThatThrownBy(() -> insertHistory(app, "BOGUS", "APPLIED"))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> insertHistory(app, null, "BOGUS"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void deletingAnApplicationRemovesHistoryEvenWithUndoLinks() {
		long u = user();
		long app = insertApplication(u, insertCompany(u, "Acme"), null);
		long first = insertHistory(app, null, "APPLIED");
		long undo = insertHistory(app, "APPLIED", "SAVED");
		jdbc.sql("UPDATE status_history SET reverted_by_id = ? WHERE id = ?").params(undo, first).update();

		jdbc.sql("DELETE FROM applications WHERE id = ?").param(app).update();

		long remaining = jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?")
			.param(app)
			.query(Long.class)
			.single();
		assertThat(remaining).isZero();
	}

	private long user() {
		return jdbc.sql("""
				INSERT INTO users (email, password_hash, timezone)
				VALUES (?, 'x', 'America/New_York') RETURNING id""")
			.param("schema-" + UUID.randomUUID() + "@example.com")
			.query(Long.class)
			.single();
	}

	private long insertCompany(long userId, String name) {
		return jdbc.sql("INSERT INTO companies (user_id, name) VALUES (?, ?) RETURNING id")
			.params(userId, name)
			.query(Long.class)
			.single();
	}

	private long insertResume(long userId, String label) {
		return jdbc.sql("INSERT INTO resumes (user_id, label) VALUES (?, ?) RETURNING id")
			.params(userId, label)
			.query(Long.class)
			.single();
	}

	private long insertApplication(long userId, long companyId, Long resumeId) {
		return jdbc.sql("""
				INSERT INTO applications (user_id, company_id, resume_id, title, status, last_status_change_at)
				VALUES (?, ?, ?, 'Engineer', 'SAVED', ?) RETURNING id""")
			.params(userId, companyId, resumeId, NOW)
			.query(Long.class)
			.single();
	}

	private long insertHistory(long applicationId, String oldStatus, String newStatus) {
		return jdbc.sql("""
				INSERT INTO status_history (application_id, old_status, new_status, occurred_at, changed_by)
				VALUES (?, ?, ?, ?, 'MANUAL') RETURNING id""")
			.params(applicationId, oldStatus, newStatus, NOW)
			.query(Long.class)
			.single();
	}

}

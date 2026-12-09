package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import dev.parkerlemery.tracker.IntegrationTest;

@IntegrationTest
class MailSyncStateRepositoryTest {

	private static final Instant T1 = Instant.parse("2026-12-06T12:00:00Z");

	private static final Instant T2 = Instant.parse("2026-12-06T13:00:00Z");

	@Autowired
	MailSyncStateRepository repository;

	@Autowired
	JdbcClient jdbc;

	@Test
	void saveThenLoadRoundTrips() {
		String key = key();
		assertThat(repository.load(key)).isEmpty();

		repository.save(key, new SyncCursor(42, 7), T1);

		assertThat(repository.load(key)).contains(new SyncCursor(42, 7));
		assertThat(updatedAt(key)).isEqualTo(T1);
	}

	@Test
	void saveTwiceUpdates() {
		String key = key();
		repository.save(key, new SyncCursor(42, 7), T1);

		repository.save(key, new SyncCursor(43, 9), T2);

		assertThat(repository.load(key)).contains(new SyncCursor(43, 9));
		assertThat(updatedAt(key)).isEqualTo(T2);
		assertThat(jdbc.sql("SELECT count(*) FROM mail_sync_state WHERE source_key = ?").param(key)
			.query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void resetDeletesTheCursor() {
		String key = key();
		String other = key();
		repository.save(key, new SyncCursor(42, 7), T1);
		repository.save(other, new SyncCursor(1, 1), T1);

		repository.reset(key);

		assertThat(repository.load(key)).isEmpty();
		assertThat(repository.load(other)).contains(new SyncCursor(1, 1));
	}

	private Instant updatedAt(String key) {
		return jdbc.sql("SELECT updated_at FROM mail_sync_state WHERE source_key = ?").param(key)
			.query(Instant.class).single();
	}

	private static String key() {
		return "user-" + UUID.randomUUID() + "@example.com:job-apps";
	}

}

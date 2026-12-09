package dev.parkerlemery.tracker.ingest;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The stored {@link SyncCursor} per {@link EmailSource#sourceKey()} ({@code mail_sync_state}). */
@Repository
public class MailSyncStateRepository {

	private final JdbcClient jdbc;

	public MailSyncStateRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<SyncCursor> load(String sourceKey) {
		return jdbc.sql("SELECT uid_validity, last_uid FROM mail_sync_state WHERE source_key = :key")
			.param("key", sourceKey)
			.query((rs, row) -> new SyncCursor(rs.getLong("uid_validity"), rs.getLong("last_uid")))
			.optional();
	}

	public void save(String sourceKey, SyncCursor cursor, Instant now) {
		jdbc.sql("""
				INSERT INTO mail_sync_state (source_key, uid_validity, last_uid, updated_at)
				VALUES (:key, :uidValidity, :lastUid, :now)
				ON CONFLICT (source_key) DO UPDATE
				   SET uid_validity = EXCLUDED.uid_validity, last_uid = EXCLUDED.last_uid,
				       updated_at = EXCLUDED.updated_at""")
			.param("key", sourceKey)
			.param("uidValidity", cursor.uidValidity())
			.param("lastUid", cursor.lastUid())
			.param("now", Timestamp.from(now))
			.update();
	}

	/** Forgets the cursor, so the next fetch starts from the beginning of the folder. */
	public void reset(String sourceKey) {
		jdbc.sql("DELETE FROM mail_sync_state WHERE source_key = :key").param("key", sourceKey).update();
	}

}

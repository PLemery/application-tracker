package dev.parkerlemery.tracker.ingest;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sender rules, always scoped to a user. Addresses are compared lowercased and a missing display name is
 * {@code ""}, so callers pass the email's sender as stored. A plain {@link Repository}: rows are written only by
 * {@link #upsert} (the entity has no generated id, so a JPA {@code save} must never be reachable).
 */
public interface SenderRuleRepository extends Repository<SenderRule, Long> {

	/** The user's rule for exactly this address and display name. */
	default Optional<SenderRule> find(long userId, String fromAddress, String fromName) {
		return findByUserIdAndFromAddressAndFromName(userId, address(fromAddress), name(fromName));
	}

	/** Saves the rule, or replaces the action of the user's existing rule for this sender. */
	default void upsert(long userId, String fromAddress, String fromName, SenderRuleAction action, Instant at) {
		upsertRow(userId, address(fromAddress), name(fromName), action.name(), Timestamp.from(at));
	}

	Optional<SenderRule> findByUserIdAndFromAddressAndFromName(long userId, String fromAddress, String fromName);

	List<SenderRule> findByUserIdOrderByFromAddressAscFromNameAscIdAsc(long userId);

	/** Raw upsert on {@code sender_rules_user_sender_uq}; callers must use {@link #upsert} (it normalizes). */
	@Transactional
	@Modifying
	@Query(value = """
			INSERT INTO sender_rules (user_id, from_address, from_name, action, created_at)
			VALUES (:userId, :fromAddress, :fromName, :action, :createdAt)
			ON CONFLICT (user_id, from_address, from_name) DO UPDATE SET action = EXCLUDED.action""",
			nativeQuery = true)
	int upsertRow(@Param("userId") long userId, @Param("fromAddress") String fromAddress,
			@Param("fromName") String fromName, @Param("action") String action, @Param("createdAt") Timestamp createdAt);

	@Transactional
	@Modifying
	@Query(value = "DELETE FROM sender_rules WHERE id = :id AND user_id = :userId", nativeQuery = true)
	int deleteOwned(@Param("id") long id, @Param("userId") long userId);

	static String address(String fromAddress) {
		return fromAddress == null ? "" : fromAddress.strip().toLowerCase(Locale.ROOT);
	}

	static String name(String fromName) {
		return fromName == null ? "" : fromName.strip();
	}

}

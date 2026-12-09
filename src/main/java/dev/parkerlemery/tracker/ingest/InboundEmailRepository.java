package dev.parkerlemery.tracker.ingest;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface InboundEmailRepository extends JpaRepository<InboundEmail, Long> {

	Optional<InboundEmail> findByIdAndUserId(long id, long userId);

	long countByUserIdAndState(long userId, InboundEmailState state);

	/** This user's emails in the state that the user never reopened. */
	List<InboundEmail> findByUserIdAndStateAndReopenedAtIsNull(long userId, InboundEmailState state);

	/** This user's emails in the state, oldest first. */
	List<InboundEmail> findByUserIdAndStateOrderByReceivedAtAscIdAsc(long userId, InboundEmailState state);

	/** This user's emails not in any of the states, most recently processed first. */
	List<InboundEmail> findByUserIdAndStateNotInOrderByProcessedAtDescIdDesc(long userId,
			Collection<InboundEmailState> states, Limit limit);

	/** This user's emails linked to the application, oldest first. */
	List<InboundEmail> findByUserIdAndApplicationIdOrderByReceivedAtAscIdAsc(long userId, long applicationId);

	/** Ids of this user's unprocessed ({@code RECEIVED}) emails, oldest first. */
	@Query(value = """
			SELECT id FROM inbound_emails
			 WHERE user_id = :userId AND state = 'RECEIVED'
			 ORDER BY received_at, id
			 LIMIT :limit""", nativeQuery = true)
	List<Long> findReceivedIds(@Param("userId") long userId, @Param("limit") int limit);

	/**
	 * Stores the message unless this user already has one with its message id (the
	 * {@code inbound_emails_user_message_uq} constraint). Returns whether a row was inserted. The
	 * received time is clamped as in {@link InboundEmail#InboundEmail(long, EmailMessage, Instant)}.
	 */
	default boolean insertIfAbsent(long userId, EmailMessage m, Instant fetchedAt) {
		return insertRow(userId, m.messageId(), m.fromAddress(), m.fromName(), m.subject(),
				Timestamp.from(InboundEmail.receivedAt(m.sentAt(), fetchedAt)), m.bodyText(),
				m.bulk(), Timestamp.from(fetchedAt)) == 1;
	}

	/**
	 * Stores a placeholder for a message that could not be read straight into review (ruling M2-R18), unless this
	 * user already has one with its message id. Returns whether a row was inserted.
	 */
	default boolean insertUnreadableIfAbsent(long userId, EmailMessage m, Instant fetchedAt, String note) {
		return insertReviewRow(userId, m.messageId(), m.fromAddress(), m.fromName(), m.subject(),
				Timestamp.from(InboundEmail.receivedAt(m.sentAt(), fetchedAt)), m.bodyText(), m.bulk(),
				Timestamp.from(fetchedAt), note) == 1;
	}

	/** Raw insert of a {@code PENDING_REVIEW} row; callers must use {@link #insertUnreadableIfAbsent}. */
	@Transactional
	@Modifying
	@Query(value = """
			INSERT INTO inbound_emails (user_id, message_id, from_address, from_name, subject, received_at,
			                            body_text, is_bulk, fetched_at, state, note, processed_at)
			VALUES (:userId, :messageId, :fromAddress, :fromName, :subject, :receivedAt, :bodyText, :bulk,
			        :fetchedAt, 'PENDING_REVIEW', :note, :fetchedAt)
			ON CONFLICT (user_id, message_id) DO NOTHING""", nativeQuery = true)
	int insertReviewRow(@Param("userId") long userId, @Param("messageId") String messageId,
			@Param("fromAddress") String fromAddress, @Param("fromName") String fromName,
			@Param("subject") String subject, @Param("receivedAt") Timestamp receivedAt,
			@Param("bodyText") String bodyText, @Param("bulk") boolean bulk, @Param("fetchedAt") Timestamp fetchedAt,
			@Param("note") String note);

	/** Raw insert with no received-at clamp; callers must use {@link #insertIfAbsent} instead. */
	@Transactional
	@Modifying
	@Query(value = """
			INSERT INTO inbound_emails (user_id, message_id, from_address, from_name, subject, received_at,
			                            body_text, is_bulk, fetched_at)
			VALUES (:userId, :messageId, :fromAddress, :fromName, :subject, :receivedAt, :bodyText, :bulk,
			        :fetchedAt)
			ON CONFLICT (user_id, message_id) DO NOTHING""", nativeQuery = true)
	int insertRow(@Param("userId") long userId, @Param("messageId") String messageId,
			@Param("fromAddress") String fromAddress, @Param("fromName") String fromName,
			@Param("subject") String subject, @Param("receivedAt") Timestamp receivedAt,
			@Param("bodyText") String bodyText, @Param("bulk") boolean bulk, @Param("fetchedAt") Timestamp fetchedAt);

}

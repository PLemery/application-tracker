package dev.parkerlemery.tracker.applications;

import static dev.parkerlemery.tracker.applications.StatusHistoryEntry.EFFECTIVE_JPQL;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Callers must check application ownership first; history rows carry no user id of their own. */
interface StatusHistoryRepository extends JpaRepository<StatusHistoryEntry, Long> {

	List<StatusHistoryEntry> findByApplicationIdOrderByIdAsc(long applicationId);

	/** The row with the highest id, effective or not: it holds the current status. */
	Optional<StatusHistoryEntry> findFirstByApplicationIdOrderByIdDesc(long applicationId);

	/** Effective rows ({@link StatusHistoryEntry#EFFECTIVE_SQL}), newest first; pass {@code Limit.of(1)}. */
	@Query("SELECT e FROM StatusHistoryEntry e WHERE e.applicationId = :applicationId AND " + EFFECTIVE_JPQL
			+ " ORDER BY e.id DESC")
	List<StatusHistoryEntry> findEffectiveNewestFirst(long applicationId, Limit limit);

	default Optional<StatusHistoryEntry> findLatestEffective(long applicationId) {
		return findEffectiveNewestFirst(applicationId, Limit.of(1)).stream().findFirst();
	}

	/** Earliest {@code occurred_at} among effective rows moving to {@code status}, or null. */
	@Query("SELECT min(e.occurredAt) FROM StatusHistoryEntry e WHERE e.applicationId = :applicationId"
			+ " AND e.newStatus = :status AND " + EFFECTIVE_JPQL)
	Instant findFirstEffectiveOccurredAt(long applicationId, ApplicationStatus status);

}

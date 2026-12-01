package dev.parkerlemery.tracker.applications;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

/** Callers must check application ownership first; history rows carry no user id of their own. */
interface StatusHistoryRepository extends JpaRepository<StatusHistoryEntry, Long> {

	List<StatusHistoryEntry> findByApplicationIdOrderByIdAsc(long applicationId);

}

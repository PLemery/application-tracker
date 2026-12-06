package dev.parkerlemery.tracker.interviews;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface InterviewRepository extends JpaRepository<Interview, Long> {

	/** Ownership is checked through the application's {@code user_id}. */
	@Query("""
			select i from Interview i
			where i.id = :interviewId
			  and exists (select 1 from JobApplication a where a.id = i.applicationId and a.userId = :userId)
			""")
	Optional<Interview> findOwned(long userId, long interviewId);

	List<Interview> findByApplicationIdOrderByScheduledAtAscIdAsc(long applicationId);

	@Query("""
			select i from Interview i
			where i.scheduledAt >= :from
			  and exists (select 1 from JobApplication a where a.id = i.applicationId and a.userId = :userId)
			order by i.scheduledAt asc, i.id asc
			""")
	List<Interview> findUpcoming(long userId, Instant from, Limit limit);

}

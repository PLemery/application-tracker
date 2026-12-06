package dev.parkerlemery.tracker.resumes;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ResumeRepository extends JpaRepository<Resume, Long> {

	Optional<Resume> findByIdAndUserId(long id, long userId);

	/** Matches the {@code resumes_user_label_uq} index on {@code (user_id, lower(label))}. */
	@Query("select r from Resume r where r.userId = :userId and lower(r.label) = lower(:label)")
	Optional<Resume> findByUserIdAndLowerLabel(long userId, String label);

}

package dev.parkerlemery.tracker.applications;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {

	Optional<JobApplication> findByIdAndUserId(long id, long userId);

	/** Matches the {@code applications_user_job_url_uq} constraint on {@code (user_id, job_url)}. */
	Optional<JobApplication> findByUserIdAndJobUrl(long userId, String jobUrl);

}

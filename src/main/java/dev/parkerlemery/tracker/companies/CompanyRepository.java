package dev.parkerlemery.tracker.companies;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CompanyRepository extends JpaRepository<Company, Long> {

	Optional<Company> findByIdAndUserId(long id, long userId);

	/** Matches the {@code companies_user_name_uq} index on {@code (user_id, lower(name))}. */
	@Query("select c from Company c where c.userId = :userId and lower(c.name) = lower(:name)")
	Optional<Company> findByUserIdAndLowerName(long userId, String name);

}

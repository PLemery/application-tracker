package dev.parkerlemery.tracker.companies;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ContactRepository extends JpaRepository<Contact, Long> {

	/** Ownership is checked through the company's {@code user_id}. */
	@Query("""
			select ct from Contact ct
			where ct.id = :contactId
			  and exists (select 1 from Company c where c.id = ct.companyId and c.userId = :userId)
			""")
	Optional<Contact> findOwned(long userId, long contactId);

	List<Contact> findByCompanyIdOrderByNameAscIdAsc(long companyId);

}

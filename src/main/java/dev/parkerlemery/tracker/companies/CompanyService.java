package dev.parkerlemery.tracker.companies;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.DemoLimits;
import dev.parkerlemery.tracker.common.NotFoundException;

@Service
public class CompanyService {

	static final int MAX_NAME_LENGTH = 200;

	private static final String VIEW_SELECT = """
			SELECT c.id, c.name, c.domain, c.website,
			       (SELECT count(*) FROM applications a
			         WHERE a.company_id = c.id AND a.user_id = c.user_id) AS application_count
			  FROM companies c
			 WHERE c.user_id = :userId
			""";

	private final CompanyRepository companies;

	private final JdbcClient jdbc;

	private final DemoLimits demoLimits;

	private final Clock clock;

	CompanyService(CompanyRepository companies, JdbcClient jdbc, DemoLimits demoLimits, Clock clock) {
		this.companies = companies;
		this.jdbc = jdbc;
		this.demoLimits = demoLimits;
		this.clock = clock;
	}

	/**
	 * Returns the user's company with this name (case-insensitive, whitespace-normalized),
	 * creating it if needed. Safe inside a caller's transaction: it never triggers a unique
	 * violation (which would abort the whole Postgres transaction), even under a concurrent insert.
	 */
	@Transactional
	public Company findOrCreate(long userId, String name) {
		String normalized = normalizeName(name);
		Optional<Company> existing = companies.findByUserIdAndLowerName(userId, normalized);
		if (existing.isPresent()) {
			return existing.get();
		}
		demoLimits.requireRoomFor(userId, DemoLimits.Kind.COMPANIES);
		jdbc.sql("""
				INSERT INTO companies (user_id, name, created_at) VALUES (:userId, :name, :createdAt)
				ON CONFLICT (user_id, lower(name)) DO NOTHING
				""")
			.param("userId", userId)
			.param("name", normalized)
			.param("createdAt", Timestamp.from(clock.instant()))
			.update();
		return companies.findByUserIdAndLowerName(userId, normalized)
			.orElseThrow(() -> new IllegalStateException("Company row missing right after insert"));
	}

	@Transactional(readOnly = true)
	public List<CompanyView> list(long userId) {
		return jdbc.sql(VIEW_SELECT + " ORDER BY lower(c.name), c.id")
			.param("userId", userId)
			.query(CompanyView.class)
			.list();
	}

	@Transactional(readOnly = true)
	public CompanyView get(long userId, long companyId) {
		return findView(userId, companyId).orElseThrow(() -> new NotFoundException("Company"));
	}

	@Transactional
	public CompanyView update(long userId, long companyId, CompanyUpdate update) {
		Company company = requireOwned(userId, companyId);
		String name = normalizeName(update.name());
		companies.findByUserIdAndLowerName(userId, name)
			.filter(existing -> !existing.getId().equals(company.getId()))
			.ifPresent(existing -> {
				throw duplicateName(name);
			});
		company.update(name, blankToNull(update.domain()), blankToNull(update.website()));
		try {
			companies.flush();
		}
		catch (DataIntegrityViolationException ex) {
			// Lost a race with a concurrent insert/rename. This method owns its transaction (no
			// caller should invoke it inside another one), so the aborted transaction just rolls back.
			throw duplicateName(name);
		}
		return get(userId, companyId);
	}

	@Transactional(readOnly = true)
	public Company requireOwned(long userId, long companyId) {
		return companies.findByIdAndUserId(companyId, userId).orElseThrow(() -> new NotFoundException("Company"));
	}

	private Optional<CompanyView> findView(long userId, long companyId) {
		return jdbc.sql(VIEW_SELECT + " AND c.id = :companyId")
			.param("userId", userId)
			.param("companyId", companyId)
			.query(CompanyView.class)
			.optional();
	}

	private static ConflictException duplicateName(String name) {
		return new ConflictException("A company named " + name + " already exists");
	}

	/** Trims and collapses inner whitespace runs to a single space. */
	static String normalizeName(String name) {
		String normalized = name == null ? "" : name.strip().replaceAll("\\s+", " ");
		if (normalized.isEmpty()) {
			throw new BadRequestException("Company name is required");
		}
		if (normalized.length() > MAX_NAME_LENGTH) {
			throw new BadRequestException("Company name must be at most " + MAX_NAME_LENGTH + " characters");
		}
		return normalized;
	}

	static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

}

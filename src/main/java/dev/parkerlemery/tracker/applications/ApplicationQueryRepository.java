package dev.parkerlemery.tracker.applications;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Read-only list, search and count queries over a user's applications. */
@Repository
public class ApplicationQueryRepository {

	private static final String FROM = """
			  FROM applications a
			  JOIN companies c ON c.id = a.company_id AND c.user_id = a.user_id
			 WHERE a.user_id = :userId
			""";

	private static final String STATUS_FILTER = " AND a.status IN (:statuses)";

	/** Full-text over title/location/notes/description, plus a literal substring of company or title. */
	private static final String TEXT_FILTER = """
			 AND (a.search_vector @@ websearch_to_tsquery('english', :q)
			      OR c.name ILIKE :like ESCAPE '\\'
			      OR a.title ILIKE :like ESCAPE '\\')
			""";

	private static final String SELECT = """
			SELECT a.id, c.name AS company_name, a.title, a.status, a.location, a.applied_at,
			       a.last_status_change_at,
			       (SELECT r.label FROM resumes r WHERE r.id = a.resume_id AND r.user_id = a.user_id) AS resume_label
			""";

	private final JdbcClient jdbc;

	ApplicationQueryRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public ApplicationPage search(long userId, ApplicationSearch s) {
		StringBuilder where = new StringBuilder(FROM);
		if (!s.statuses().isEmpty()) {
			where.append(STATUS_FILTER);
		}
		if (s.hasText()) {
			where.append(TEXT_FILTER);
		}
		long total = bind(jdbc.sql("SELECT count(*)" + where), userId, s).query(Long.class).single();
		List<ApplicationSummary> items = bind(
				jdbc.sql(SELECT + where + " ORDER BY " + s.sort().orderBy() + " LIMIT :limit OFFSET :offset"),
				userId, s)
			.param("limit", s.size())
			.param("offset", (long) s.page() * s.size())
			.query(ApplicationQueryRepository::summary)
			.list();
		return new ApplicationPage(items, s.page(), s.size(), total);
	}

	/** Application count per status for the user; every status is present, zeros included. */
	@Transactional(readOnly = true)
	public Map<ApplicationStatus, Long> countByStatus(long userId) {
		return countByStatus(userId, null);
	}

	/**
	 * Like {@link #countByStatus(long)}, but only applications matching the search text {@code q}
	 * (the same matching as {@link #search}); a null or blank {@code q} counts everything.
	 */
	@Transactional(readOnly = true)
	public Map<ApplicationStatus, Long> countByStatus(long userId, String q) {
		Map<ApplicationStatus, Long> counts = new EnumMap<>(ApplicationStatus.class);
		for (ApplicationStatus status : ApplicationStatus.values()) {
			counts.put(status, 0L);
		}
		ApplicationSearch textOnly = new ApplicationSearch(null, q, null, 0, ApplicationSearch.DEFAULT_SIZE);
		String where = FROM + (textOnly.hasText() ? TEXT_FILTER : "");
		bind(jdbc.sql("SELECT a.status, count(*) AS n" + where + " GROUP BY a.status"), userId, textOnly)
			.query((rs, row) -> counts.put(ApplicationStatus.valueOf(rs.getString("status")), rs.getLong("n")))
			.list();
		return counts;
	}

	/** Makes {@code %}, {@code _} and {@code \} match literally in a LIKE pattern with ESCAPE '\'. */
	static String escapeLike(String text) {
		StringBuilder out = new StringBuilder(text.length());
		for (char ch : text.toCharArray()) {
			if (ch == '\\' || ch == '%' || ch == '_') {
				out.append('\\');
			}
			out.append(ch);
		}
		return out.toString();
	}

	private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, long userId, ApplicationSearch s) {
		spec = spec.param("userId", userId);
		if (!s.statuses().isEmpty()) {
			spec = spec.param("statuses", s.statuses().stream().map(Enum::name).sorted().toList());
		}
		if (s.hasText()) {
			String q = s.q().strip();
			spec = spec.param("q", q).param("like", "%" + escapeLike(q) + "%");
		}
		return spec;
	}

	private static ApplicationSummary summary(ResultSet rs, int row) throws SQLException {
		return new ApplicationSummary(rs.getLong("id"), rs.getString("company_name"), rs.getString("title"),
				ApplicationStatus.valueOf(rs.getString("status")), rs.getString("location"),
				instant(rs.getTimestamp("applied_at")), instant(rs.getTimestamp("last_status_change_at")),
				rs.getString("resume_label"));
	}

	private static Instant instant(Timestamp ts) {
		return ts == null ? null : ts.toInstant();
	}

}

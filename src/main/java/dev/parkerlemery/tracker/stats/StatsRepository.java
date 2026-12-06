package dev.parkerlemery.tracker.stats;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import dev.parkerlemery.tracker.applications.ApplicationQueryRepository;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.StatusHistoryEntry;

/**
 * Dashboard stats, derived from the user's <em>effective</em> status history only (never from
 * {@code applications.applied_at} or {@code last_status_change_at}); "awaiting" alone uses the
 * current {@code applications.status}.
 */
@Repository
public class StatsRepository {

	static final String NO_RESUME = "No resume";

	/** The user's effective history rows. Every query starts here, so every query is user-filtered. */
	private static final String EFFECTIVE = """
			effective AS (
			  SELECT application_id, new_status, occurred_at, changed_by
			    FROM status_history
			   WHERE application_id IN (SELECT id FROM applications WHERE user_id = :userId)
			     AND %s
			)""".formatted(StatusHistoryEntry.EFFECTIVE_SQL);

	/** Per application, which funnel stages it reached. */
	private static final String REACHED = """
			reached AS (
			  SELECT application_id,
			         bool_or(new_status IN ('APPLIED','OA','INTERVIEW','OFFER','REJECTED','GHOSTED')) AS applied,
			         bool_or(new_status IN ('OA','INTERVIEW','OFFER')) AS oa,
			         bool_or(new_status IN ('INTERVIEW','OFFER')) AS interview,
			         bool_or(new_status = 'OFFER') AS offer
			    FROM effective
			   GROUP BY application_id
			)""";

	/** Earliest effective move to APPLIED. */
	private static final String APPLIED_TIME = """
			applied_time AS (
			  SELECT application_id, min(occurred_at) AS applied_at
			    FROM effective
			   WHERE new_status = 'APPLIED'
			   GROUP BY application_id
			)""";

	/** Earliest effective, non-scheduler move after applying that is a real answer from the company. */
	private static final String FIRST_RESPONSE = """
			first_response AS (
			  SELECT e.application_id, min(e.occurred_at) AS responded_at
			    FROM effective e
			    JOIN applied_time t ON t.application_id = e.application_id
			   WHERE e.occurred_at > t.applied_at
			     AND e.changed_by <> 'SCHEDULER'
			     AND e.new_status NOT IN ('APPLIED','GHOSTED','WITHDRAWN')
			   GROUP BY e.application_id
			)""";

	private static final String RESPONSE_CTES = "WITH " + EFFECTIVE + ",\n" + APPLIED_TIME + ",\n" + FIRST_RESPONSE;

	private static final String FUNNEL_SQL = "WITH " + EFFECTIVE + ",\n" + REACHED + """

			SELECT count(*) FILTER (WHERE applied) AS applied,
			       count(*) FILTER (WHERE oa) AS oa,
			       count(*) FILTER (WHERE interview) AS interview,
			       count(*) FILTER (WHERE offer) AS offer
			  FROM reached
			""";

	private static final String RESUME_SQL = "WITH " + EFFECTIVE + ",\n" + REACHED + """

			SELECT a.resume_id, coalesce(r.label, '%s') AS label,
			       count(*) AS applied, count(*) FILTER (WHERE x.oa) AS callbacks
			  FROM reached x
			  JOIN applications a ON a.id = x.application_id AND a.user_id = :userId
			  LEFT JOIN resumes r ON r.id = a.resume_id AND r.user_id = a.user_id
			 WHERE x.applied
			 GROUP BY a.resume_id, r.label
			 ORDER BY applied DESC, label
			""".formatted(NO_RESUME);

	private static final String RESPONSE_TIME_SQL = RESPONSE_CTES + """
			,
			durations AS (
			  SELECT (extract(epoch FROM f.responded_at - t.applied_at) / 86400)::float8 AS days
			    FROM first_response f
			    JOIN applied_time t ON t.application_id = f.application_id
			)
			SELECT (SELECT count(*) FROM durations) AS responded,
			       (SELECT count(*) FROM applications WHERE user_id = :userId AND status = 'APPLIED') AS awaiting,
			       (SELECT round(avg(days)::numeric, 1) FROM durations) AS average_days,
			       (SELECT round((percentile_cont(0.5) WITHIN GROUP (ORDER BY days))::numeric, 1)
			          FROM durations) AS median_days
			""";

	private static final String WEEKLY_SQL = RESPONSE_CTES + """
			,
			weeks AS (
			  SELECT generate_series(CAST(:fromWeek AS timestamp), CAST(:toWeek AS timestamp), interval '1 week')::date
			         AS week_start
			)
			SELECT w.week_start,
			       (SELECT count(*) FROM applied_time t
			         WHERE date_trunc('week', t.applied_at AT TIME ZONE :zone)::date = w.week_start) AS applied,
			       (SELECT count(*) FROM first_response f
			         WHERE date_trunc('week', f.responded_at AT TIME ZONE :zone)::date = w.week_start) AS responses
			  FROM weeks w
			 ORDER BY w.week_start
			""";

	private final JdbcClient jdbc;

	private final ApplicationQueryRepository applications;

	StatsRepository(JdbcClient jdbc, ApplicationQueryRepository applications) {
		this.jdbc = jdbc;
		this.applications = applications;
	}

	@Transactional(readOnly = true)
	public FunnelStats funnel(long userId) {
		Map<ApplicationStatus, Long> current = applications.countByStatus(userId);
		return jdbc.sql(FUNNEL_SQL)
			.param("userId", userId)
			.query((rs, row) -> new FunnelStats(rs.getLong("applied"), rs.getLong("oa"), rs.getLong("interview"),
					rs.getLong("offer"), current))
			.single();
	}

	/** Per resume (applications that reached APPLIED), ordered by applied desc, then label. */
	@Transactional(readOnly = true)
	public List<ResumePerformance> resumePerformance(long userId) {
		return jdbc.sql(RESUME_SQL).param("userId", userId).query((rs, row) -> {
			long applied = rs.getLong("applied");
			long callbacks = rs.getLong("callbacks");
			return new ResumePerformance(rs.getObject("resume_id", Long.class), rs.getString("label"), applied,
					callbacks, applied == 0 ? 0.0 : (double) callbacks / applied);
		}).list();
	}

	@Transactional(readOnly = true)
	public ResponseTimeStats responseTime(long userId) {
		return jdbc.sql(RESPONSE_TIME_SQL)
			.param("userId", userId)
			.query((rs, row) -> new ResponseTimeStats(rs.getLong("responded"), rs.getLong("awaiting"),
					days(rs, "average_days"), days(rs, "median_days")))
			.single();
	}

	/**
	 * One row per week (Monday in {@code zone}) from {@code fromWeekStart} to {@code toWeekStart}
	 * inclusive, weeks without activity included as zeros.
	 */
	@Transactional(readOnly = true)
	public List<WeeklyActivity> weekly(long userId, ZoneId zone, LocalDate fromWeekStart, LocalDate toWeekStart) {
		requireMonday(fromWeekStart);
		requireMonday(toWeekStart);
		return jdbc.sql(WEEKLY_SQL)
			.param("userId", userId)
			.param("zone", zone.getId())
			.param("fromWeek", fromWeekStart)
			.param("toWeek", toWeekStart)
			.query((rs, row) -> new WeeklyActivity(rs.getObject("week_start", LocalDate.class), rs.getLong("applied"),
					rs.getLong("responses")))
			.list();
	}

	private static void requireMonday(LocalDate weekStart) {
		if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw new IllegalArgumentException("Week start must be a Monday, got " + weekStart);
		}
	}

	/** Already rounded to one decimal in SQL. */
	private static Double days(ResultSet rs, String column) throws SQLException {
		BigDecimal value = rs.getBigDecimal(column);
		return value == null ? null : value.doubleValue();
	}

}

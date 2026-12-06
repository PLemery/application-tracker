package dev.parkerlemery.tracker.stats;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import org.springframework.stereotype.Service;

import dev.parkerlemery.tracker.auth.UserService;

/** Dashboard stats for one user; weeks are bucketed in the user's timezone. */
@Service
public class StatsService {

	private final StatsRepository stats;

	private final UserService users;

	private final Clock clock;

	StatsService(StatsRepository stats, UserService users, Clock clock) {
		this.stats = stats;
		this.users = users;
		this.clock = clock;
	}

	public FunnelStats funnel(long userId) {
		return stats.funnel(userId);
	}

	public List<ResumePerformance> resumePerformance(long userId) {
		return stats.resumePerformance(userId);
	}

	public ResponseTimeStats responseTime(long userId) {
		return stats.responseTime(userId);
	}

	/** The last {@code weeks} weeks, oldest first, ending with the current week in the user's zone. */
	public List<WeeklyActivity> weekly(long userId, int weeks) {
		if (weeks < 1) {
			throw new IllegalArgumentException("weeks must be at least 1, got " + weeks);
		}
		ZoneId zone = users.timezoneOf(userId);
		LocalDate currentWeek = LocalDate.ofInstant(clock.instant(), zone)
			.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		return stats.weekly(userId, zone, currentWeek.minusWeeks(weeks - 1L), currentWeek);
	}

}

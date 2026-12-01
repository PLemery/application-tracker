package dev.parkerlemery.tracker.stats;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1/stats")
class StatsApiController {

	private final StatsService stats;

	StatsApiController(StatsService stats) {
		this.stats = stats;
	}

	@GetMapping("/funnel")
	FunnelStats funnel(@CurrentUserId long userId) {
		return stats.funnel(userId);
	}

	@GetMapping("/resume-performance")
	List<ResumePerformance> resumePerformance(@CurrentUserId long userId) {
		return stats.resumePerformance(userId);
	}

	@GetMapping("/response-time")
	ResponseTimeStats responseTime(@CurrentUserId long userId) {
		return stats.responseTime(userId);
	}

	/** Bad values (out of 1-52, or not a number) are a 400 ProblemDetail via method validation. */
	@GetMapping("/weekly")
	List<WeeklyActivity> weekly(@CurrentUserId long userId,
			@RequestParam(defaultValue = "12") @Min(1) @Max(52) int weeks) {
		return stats.weekly(userId, weeks);
	}

}

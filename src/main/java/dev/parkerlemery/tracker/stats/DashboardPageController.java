package dev.parkerlemery.tracker.stats;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import tools.jackson.databind.json.JsonMapper;

import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.common.CurrentUserId;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;

/**
 * The stats dashboard. Chart data goes to the page as JSON in {@code data-*} attributes (escaped by
 * Thymeleaf, un-escaped by the browser's {@code dataset}), which {@code dashboard.js} draws with
 * Chart.js; week labels are formatted here so the script does no date math. With nothing applied
 * yet the page shows an empty state and no charts.
 */
@Controller
class DashboardPageController {

	static final int WEEKS = 12;

	static final int UPCOMING = 5;

	static final String NONE = "—";

	private static final DateTimeFormatter WEEK_LABEL = DateTimeFormatter.ofPattern("MMM d", Locale.US);

	private static final List<ApplicationStatus> FUNNEL_STAGES = List.of(ApplicationStatus.APPLIED,
			ApplicationStatus.OA, ApplicationStatus.INTERVIEW, ApplicationStatus.OFFER);

	private final StatsService stats;

	private final InterviewService interviews;

	private final JobApplicationService applications;

	private final JsonMapper json;

	private final Clock clock;

	DashboardPageController(StatsService stats, InterviewService interviews, JobApplicationService applications,
			JsonMapper json, Clock clock) {
		this.stats = stats;
		this.interviews = interviews;
		this.applications = applications;
		this.json = json;
		this.clock = clock;
	}

	@GetMapping("/dashboard")
	String dashboard(@CurrentUserId long userId, Model model) {
		FunnelStats funnel = stats.funnel(userId);
		boolean empty = funnel.applied() == 0;
		model.addAttribute("empty", empty);
		model.addAttribute("resumeRows", stats.resumePerformance(userId).stream()
			.map(r -> new ResumeRow(r.label(), r.applied(), r.callbacks(), percent(r.callbacks(), r.applied())))
			.toList());
		model.addAttribute("upcoming", upcoming(userId));
		if (empty) {
			return "dashboard";
		}

		ResponseTimeStats responseTime = stats.responseTime(userId);
		model.addAttribute("funnel", funnel);
		model.addAttribute("responseRate", percent(responseTime.responded(), funnel.applied()));
		model.addAttribute("averageReply", responseTime.averageDays() == null ? NONE
				: String.format(Locale.US, "%.1f days", responseTime.averageDays()));
		model.addAttribute("awaiting", responseTime.awaiting());

		model.addAttribute("funnelJson", json.writeValueAsString(Map.of(
				"labels", FUNNEL_STAGES.stream().map(ApplicationStatus::label).toList(),
				"values", List.of(funnel.applied(), funnel.oa(), funnel.interview(), funnel.offer()))));
		List<WeeklyActivity> weekly = stats.weekly(userId, WEEKS);
		model.addAttribute("weeklyJson", json.writeValueAsString(Map.of(
				"labels", weekly.stream().map(w -> WEEK_LABEL.format(w.weekStart())).toList(),
				"applied", weekly.stream().map(WeeklyActivity::applied).toList(),
				"responses", weekly.stream().map(WeeklyActivity::responses).toList())));
		return "dashboard";
	}

	/** A whole percent, such as "50%"; "—" when there is nothing to divide by. */
	static String percent(long part, long whole) {
		return whole == 0 ? NONE : Math.round(100.0 * part / whole) + "%";
	}

	/** The next interviews with their application's company and title, for links. */
	private List<UpcomingInterview> upcoming(long userId) {
		Instant now = clock.instant();
		return interviews.upcoming(userId, now, UPCOMING).stream().map(i -> {
			ApplicationDetails job = applications.get(userId, i.applicationId());
			return new UpcomingInterview(job.id(), job.companyName(), job.title(), i.scheduledAt(), i.type());
		}).toList();
	}

	public record ResumeRow(String label, long applied, long callbacks, String callbackRate) {
	}

	public record UpcomingInterview(long applicationId, String companyName, String title, Instant scheduledAt,
			InterviewType type) {
	}

}

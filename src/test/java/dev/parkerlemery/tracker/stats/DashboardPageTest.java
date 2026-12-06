package dev.parkerlemery.tracker.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.UnsupportedEncodingException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.util.HtmlUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class DashboardPageTest {

	static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	InterviewService interviews;

	@Autowired
	ResumeService resumes;

	@Autowired
	JsonMapper json;

	@Autowired
	Clock clock;

	private Instant daysAgo(int days) {
		return clock.instant().minus(Duration.ofDays(days));
	}

	private long create(TestUser u, String company, Long resumeId, ApplicationStatus status, Instant at) {
		var cmd = new CreateApplicationCommand(company, "Backend Engineer", null, null, null, resumeId, null, null,
				null, null, null, null, status, at);
		return applications.create(u.id(), cmd).id();
	}

	/** The fixture's application that got an answer. */
	private long answeredId;

	/** Two applied (one with a resume), one of which answered 4 days later; one saved. */
	private TestUser fixture() {
		TestUser u = testUsers.create("America/New_York");
		long resume = resumes.create(u.id(), new ResumeRequest("Backend <v2>", null)).id();
		long answered = create(u, "Stripe", resume, ApplicationStatus.APPLIED, daysAgo(10));
		statuses.changeStatus(u.id(), answered, ApplicationStatus.OA, daysAgo(6), null);
		answeredId = answered;
		create(u, "Plaid", null, ApplicationStatus.APPLIED, daysAgo(9));
		create(u, "Ramp", null, ApplicationStatus.SAVED, null);
		return u;
	}

	private String dashboard(TestUser u) {
		MvcTestResult result = mvc.get().uri("/dashboard").with(PageAuth.as(u)).exchange();
		assertThat(result).hasStatusOk();
		try {
			return result.getResponse().getContentAsString();
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** An attribute value as the browser's {@code dataset} would see it. */
	private JsonNode dataAttribute(String body, String name) {
		Matcher m = Pattern.compile("id=\"dashboard-charts\"[^>]*\\s" + name + "=\"([^\"]*)\"").matcher(body);
		if (!m.find()) {
			m = Pattern.compile("\\s" + name + "=\"([^\"]*)\"[^>]*id=\"dashboard-charts\"").matcher(body);
			assertThat(m.find()).as("%s on #dashboard-charts", name).isTrue();
		}
		return json.readTree(HtmlUtils.htmlUnescape(m.group(1)));
	}

	/** The value shown on the stat card with the given label. */
	private static String card(String body, String label) {
		Matcher m = Pattern
			.compile("class=\"app-stat-label\"[^>]*>\\s*" + Pattern.quote(label)
					+ "\\s*</p>\\s*<p class=\"app-stat-value\"[^>]*>([^<]*)</p>")
			.matcher(body);
		assertThat(m.find()).as("stat card %s", label).isTrue();
		return m.group(1).strip();
	}

	@Test
	void dashboardShowsCardsFromStats() {
		TestUser u = fixture();
		long stripe = answeredId;
		interviews.create(u.id(), stripe,
				new InterviewRequest(clock.instant().plus(Duration.ofDays(3)), InterviewType.TECHNICAL, null));
		// Another user's data never shows.
		TestUser other = testUsers.create();
		long theirs = create(other, "Secret Corp", null, ApplicationStatus.APPLIED, daysAgo(1));
		interviews.create(other.id(), theirs,
				new InterviewRequest(clock.instant().plus(Duration.ofDays(1)), InterviewType.ONSITE, null));

		String body = dashboard(u);

		assertThat(card(body, "Applied")).isEqualTo("2");
		// 1 responded of 2 applied.
		assertThat(card(body, "Response rate")).isEqualTo("50%");
		assertThat(card(body, "Avg. reply time")).isEqualTo("4.0 days");
		assertThat(card(body, "Waiting")).isEqualTo("1");
		assertThat(body).contains("50%")
			.contains("Responses to applications you marked as applied")
			.contains("Still at Applied, with no reply yet")
			.contains("From applying to the first reply")
			// Resume table: escaped label, applied, callbacks, rate.
			.containsPattern("<td>Backend &lt;v2&gt;</td>\\s*<td[^>]*>1</td>\\s*<td[^>]*>1</td>\\s*<td[^>]*>100%</td>")
			.containsPattern("<td>No resume</td>\\s*<td[^>]*>1</td>\\s*<td[^>]*>0</td>\\s*<td[^>]*>0%</td>")
			// Upcoming interview, linked to its application.
			.contains("<a href=\"/applications/" + stripe + "\">Stripe · Backend Engineer</a>")
			.contains("Technical")
			.doesNotContain("Secret Corp")
			.doesNotContain("Add your first application")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");
	}

	@Test
	void responseRateIsRoundedToAWholePercentAndRepliesCanBeMissing() {
		TestUser u = fixture();
		create(u, "Figma", null, ApplicationStatus.APPLIED, daysAgo(2));

		assertThat(card(dashboard(u), "Response rate")).isEqualTo("33%");

		TestUser noReplies = testUsers.create();
		create(noReplies, "Figma", null, ApplicationStatus.APPLIED, daysAgo(2));
		String body = dashboard(noReplies);
		assertThat(card(body, "Response rate")).isEqualTo("0%");
		assertThat(card(body, "Avg. reply time")).isEqualTo("—");
	}

	@Test
	void chartDataIsInDataAttributesAsJson() {
		TestUser u = fixture();

		String body = dashboard(u);

		JsonNode funnel = dataAttribute(body, "data-funnel");
		assertThat(funnel.get("labels").valueStream().map(JsonNode::asString))
			.containsExactly("Applied", "OA", "Interview", "Offer");
		assertThat(funnel.get("values").valueStream().map(JsonNode::isNumber)).hasSize(4).containsOnly(true);
		assertThat(funnel.get("values").valueStream().map(JsonNode::asLong)).containsExactly(2L, 1L, 0L, 0L);

		JsonNode weekly = dataAttribute(body, "data-weekly");
		LocalDate thisWeek = LocalDate.ofInstant(clock.instant(), NEW_YORK)
			.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		DateTimeFormatter label = DateTimeFormatter.ofPattern("MMM d", Locale.US);
		assertThat(weekly.get("labels")).hasSize(12);
		assertThat(weekly.get("labels").get(0).asString()).isEqualTo(label.format(thisWeek.minusWeeks(11)));
		assertThat(weekly.get("labels").get(11).asString()).isEqualTo(label.format(thisWeek));
		assertThat(weekly.get("applied")).hasSize(12);
		assertThat(weekly.get("responses")).hasSize(12);
		assertThat(weekly.get("applied").valueStream().mapToLong(JsonNode::asLong).sum()).isEqualTo(2);
		assertThat(weekly.get("responses").valueStream().mapToLong(JsonNode::asLong).sum()).isEqualTo(1);

		assertThat(body).containsPattern("<canvas[^>]*id=\"funnel-chart\"")
			.containsPattern("<canvas[^>]*id=\"weekly-chart\"")
			.containsPattern("<script src=\"/vendor/chart-4.6.2.umd.min.js\" defer></script>\\s*"
					+ "<script src=\"/js/dashboard.js\" defer></script>");
	}

	@Test
	void emptyDashboardShowsEmptyState() {
		TestUser u = testUsers.create();
		create(u, "Ramp", null, ApplicationStatus.SAVED, null);

		String body = dashboard(u);

		assertThat(body).contains("Add your first application to see stats")
			.contains("href=\"/applications/new\"")
			.satisfies(page -> assertThat(page.split("href=\"/applications/new\"", -1)).hasSize(2))
			.doesNotContain("<canvas")
			.doesNotContain("dashboard-charts")
			.doesNotContain("data-funnel")
			.doesNotContain("chart-4.6.2")
			.doesNotContain("dashboard.js")
			.doesNotContain("Response rate");
	}

	@Test
	void requiresSignIn() {
		assertThat(mvc.get().uri("/dashboard").exchange()).hasStatus3xxRedirection();
	}

}

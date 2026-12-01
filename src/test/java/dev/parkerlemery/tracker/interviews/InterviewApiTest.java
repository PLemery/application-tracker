package dev.parkerlemery.tracker.interviews;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class InterviewApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	InterviewService interviews;

	@Autowired
	JdbcClient jdbc;

	private static final String INTERVIEW_JSON = """
			{"scheduledAt":"2030-03-04T15:00:00Z","type":"PHONE_SCREEN","notes":"Recruiter call"}
			""";

	private MvcTestResult send(String method, String uri, TestUser user, String json) {
		var request = switch (method) {
			case "POST" -> mvc.post().uri(uri);
			case "PUT" -> mvc.put().uri(uri);
			default -> throw new IllegalArgumentException(method);
		};
		return request.with(apiAuth.bearer(user)).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
	}

	private static long id(MvcTestResult result) throws Exception {
		return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private long createApplication(TestUser user) throws Exception {
		MvcTestResult created = send("POST", "/api/v1/applications", user, """
				{"companyName":"Stripe","title":"Backend Engineer"}
				""");
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return id(created);
	}

	private long createInterview(TestUser user, long appId, String json) throws Exception {
		MvcTestResult created = send("POST", "/api/v1/applications/" + appId + "/interviews", user, json);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return id(created);
	}

	private long interviewCount(long appId) {
		return jdbc.sql("SELECT count(*) FROM interviews WHERE application_id = ?").param(appId)
			.query(Long.class)
			.single();
	}

	@Test
	void interviewCrudRoundTrip() throws Exception {
		TestUser u = testUsers.create();
		long appId = createApplication(u);

		MvcTestResult created = send("POST", "/api/v1/applications/" + appId + "/interviews", u, INTERVIEW_JSON);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		assertThat(created).bodyJson().extractingPath("$.applicationId").isEqualTo((int) appId);
		assertThat(created).bodyJson().extractingPath("$.scheduledAt").isEqualTo("2030-03-04T15:00:00Z");
		assertThat(created).bodyJson().extractingPath("$.type").isEqualTo("PHONE_SCREEN");
		assertThat(created).bodyJson().extractingPath("$.notes").isEqualTo("Recruiter call");
		long interviewId = id(created);

		// An earlier interview lists first: ascending by scheduledAt.
		long earlierId = createInterview(u, appId, """
				{"scheduledAt":"2030-03-01T15:00:00Z","type":"OTHER"}
				""");
		MvcTestResult list = mvc.get().uri("/api/v1/applications/" + appId + "/interviews").with(apiAuth.bearer(u))
			.exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$[*].id").asArray()
			.containsExactly((int) earlierId, (int) interviewId);

		MvcTestResult updated = send("PUT", "/api/v1/interviews/" + interviewId, u, """
				{"scheduledAt":"2030-03-05T16:30:00Z","type":"TECHNICAL","notes":"   "}
				""");
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.id").isEqualTo((int) interviewId);
		assertThat(updated).bodyJson().extractingPath("$.scheduledAt").isEqualTo("2030-03-05T16:30:00Z");
		assertThat(updated).bodyJson().extractingPath("$.type").isEqualTo("TECHNICAL");
		assertThat(updated).bodyJson().extractingPath("$.notes").isNull();

		assertThat(mvc.delete().uri("/api/v1/interviews/" + interviewId).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(interviewCount(appId)).isEqualTo(1);
		assertThat(mvc.delete().uri("/api/v1/interviews/" + interviewId).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void addingInterviewDoesNotChangeStatus() throws Exception {
		TestUser u = testUsers.create();
		long appId = createApplication(u);
		long historyBefore = jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?").param(appId)
			.query(Long.class)
			.single();

		createInterview(u, appId, INTERVIEW_JSON);

		MvcTestResult app = mvc.get().uri("/api/v1/applications/" + appId).with(apiAuth.bearer(u)).exchange();
		assertThat(app).hasStatusOk();
		assertThat(app).bodyJson().extractingPath("$.status").isEqualTo("SAVED");
		long historyAfter = jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?").param(appId)
			.query(Long.class)
			.single();
		assertThat(historyAfter).isEqualTo(historyBefore);
	}

	@Test
	void otherUsersApplicationOrInterviewIs404() throws Exception {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long appId = createApplication(owner);
		long interviewId = createInterview(owner, appId, INTERVIEW_JSON);

		assertThat(mvc.get().uri("/api/v1/applications/" + appId + "/interviews").with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(send("POST", "/api/v1/applications/" + appId + "/interviews", other, INTERVIEW_JSON))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(send("PUT", "/api/v1/interviews/" + interviewId, other, """
				{"scheduledAt":"2031-01-01T00:00:00Z","type":"FINAL","notes":"hijacked"}
				""")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.delete().uri("/api/v1/interviews/" + interviewId).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);

		// Nothing was created, changed, or deleted.
		assertThat(interviewCount(appId)).isEqualTo(1);
		var row = jdbc.sql("SELECT type, notes, scheduled_at FROM interviews WHERE id = ?").param(interviewId)
			.query((rs, n) -> List.of(rs.getString("type"), rs.getString("notes"),
					rs.getTimestamp("scheduled_at").toInstant().toString()))
			.single();
		assertThat(row).containsExactly("PHONE_SCREEN", "Recruiter call", "2030-03-04T15:00:00Z");
	}

	@Test
	void missingTypeIs400() throws Exception {
		TestUser u = testUsers.create();
		long appId = createApplication(u);

		MvcTestResult result = send("POST", "/api/v1/applications/" + appId + "/interviews", u, """
				{"scheduledAt":"2030-03-04T15:00:00Z"}
				""");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("type");
		assertThat(interviewCount(appId)).isZero();
	}

	@Test
	void upcomingReturnsOnlyFutureOwnInterviewsInOrder() throws Exception {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long appA = createApplication(u);
		long appB = id(send("POST", "/api/v1/applications", u, """
				{"companyName":"Datadog","title":"Platform Engineer"}
				"""));
		long otherApp = createApplication(other);
		Instant from = Instant.parse("2030-06-01T00:00:00Z");

		createInterview(u, appA, "{\"scheduledAt\":\"2030-05-31T23:59:59Z\",\"type\":\"OTHER\"}"); // past
		long atFrom = createInterview(u, appB, "{\"scheduledAt\":\"2030-06-01T00:00:00Z\",\"type\":\"ONSITE\"}");
		long later = createInterview(u, appA, "{\"scheduledAt\":\"2030-06-10T00:00:00Z\",\"type\":\"FINAL\"}");
		long soon = createInterview(u, appA, "{\"scheduledAt\":\"2030-06-02T00:00:00Z\",\"type\":\"TECHNICAL\"}");
		createInterview(u, appB, "{\"scheduledAt\":\"2030-06-20T00:00:00Z\",\"type\":\"BEHAVIORAL\"}"); // past limit
		createInterview(other, otherApp, "{\"scheduledAt\":\"2030-06-01T12:00:00Z\",\"type\":\"OTHER\"}");

		List<InterviewView> upcoming = interviews.upcoming(u.id(), from, 3);

		assertThat(upcoming).extracting(InterviewView::id).containsExactly(atFrom, soon, later);
	}

	@Test
	void upcomingRejectsALimitBelowOne() {
		TestUser u = testUsers.create();
		Instant from = Instant.parse("2030-06-01T00:00:00Z");

		assertThatIllegalArgumentException().isThrownBy(() -> interviews.upcoming(u.id(), from, 0))
			.withMessage("limit must be at least 1, got 0");
		assertThatIllegalArgumentException().isThrownBy(() -> interviews.upcoming(u.id(), from, -1));
	}

}

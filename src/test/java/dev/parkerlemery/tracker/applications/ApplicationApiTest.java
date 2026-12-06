package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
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
class ApplicationApiTest {

	private static final String CREATE_JSON = """
			{"companyName":"Stripe","title":"Backend Engineer","jobUrl":"https://stripe.com/jobs/1",
			 "location":"Remote","foundVia":"LINKEDIN","salaryMin":150000,"salaryMax":200000,
			 "salaryCurrency":"usd","salaryPeriod":"YEAR","notes":"Referral from Ada"}
			""";

	private static final String UPDATE_JSON = """
			{"companyName":"Stripe","title":"Staff Backend Engineer","jobUrl":"https://stripe.com/jobs/1",
			 "location":"NYC","salaryMin":180000,"salaryMax":240000,"salaryCurrency":"USD","salaryPeriod":"YEAR"}
			""";

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	JdbcClient jdbc;

	private MvcTestResult send(String method, String uri, TestUser user, String json) {
		var request = switch (method) {
			case "POST" -> mvc.post().uri(uri);
			case "PUT" -> mvc.put().uri(uri);
			default -> throw new IllegalArgumentException(method);
		};
		return request.with(apiAuth.bearer(user)).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
	}

	private long create(TestUser user, String json) throws Exception {
		MvcTestResult created = send("POST", "/api/v1/applications", user, json);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private Row row(long id) {
		return jdbc.sql("SELECT title, status, version FROM applications WHERE id = ?").param(id)
			.query(Row.class)
			.single();
	}

	private long historyCount(long id) {
		return jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = ?").param(id)
			.query(Long.class)
			.single();
	}

	private long applicationCount(long userId) {
		return jdbc.sql("SELECT count(*) FROM applications WHERE user_id = ?").param(userId)
			.query(Long.class)
			.single();
	}

	record Row(String title, String status, long version) {
	}

	@Test
	void createGetUpdateDeleteRoundTrip() throws Exception {
		TestUser u = testUsers.create();

		MvcTestResult created = send("POST", "/api/v1/applications", u, CREATE_JSON);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		long id = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
		assertThat(created).hasHeader(HttpHeaders.LOCATION, "http://localhost/api/v1/applications/" + id);
		assertThat(created).bodyJson().extractingPath("$.companyName").isEqualTo("Stripe");
		assertThat(created).bodyJson().extractingPath("$.status").isEqualTo("SAVED");
		assertThat(created).bodyJson().extractingPath("$.salaryCurrency").isEqualTo("USD");
		assertThat(created).bodyJson().extractingPath("$.foundVia").isEqualTo("LINKEDIN");
		assertThat(historyCount(id)).isEqualTo(1);

		MvcTestResult got = mvc.get().uri("/api/v1/applications/" + id).with(apiAuth.bearer(u)).exchange();
		assertThat(got).hasStatusOk();
		assertThat(got.getResponse().getContentAsString()).isEqualTo(created.getResponse().getContentAsString());

		MvcTestResult updated = send("PUT", "/api/v1/applications/" + id, u, UPDATE_JSON);
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.title").isEqualTo("Staff Backend Engineer");
		assertThat(updated).bodyJson().extractingPath("$.location").isEqualTo("NYC");
		// Fields omitted from the PUT body are cleared (full replacement).
		assertThat(updated).bodyJson().extractingPath("$.notes").isNull();
		assertThat(updated).bodyJson().extractingPath("$.foundVia").isNull();
		assertThat(updated).bodyJson().extractingPath("$.status").isEqualTo("SAVED");

		assertThat(mvc.delete().uri("/api/v1/applications/" + id).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(applicationCount(u.id())).isZero();
		assertThat(historyCount(id)).isZero();
		assertThat(mvc.get().uri("/api/v1/applications/" + id).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void createWithInitialStatusAndDuplicateUrlIs409() throws Exception {
		TestUser u = testUsers.create();
		MvcTestResult created = send("POST", "/api/v1/applications", u, """
				{"companyName":"Stripe","title":"Backend","jobUrl":"https://stripe.com/jobs/9",
				 "initialStatus":"APPLIED","initialStatusAt":"2026-10-01T16:00:00Z"}
				""");
		assertThat(created).hasStatus(HttpStatus.CREATED);
		assertThat(created).bodyJson().extractingPath("$.appliedAt").isEqualTo("2026-10-01T16:00:00Z");

		MvcTestResult dup = send("POST", "/api/v1/applications", u,
				"{\"companyName\":\"Stripe\",\"title\":\"Other\",\"jobUrl\":\"https://stripe.com/jobs/9\"}");
		assertThat(dup).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(dup).bodyJson().extractingPath("$.detail")
			.isEqualTo("You already have an application for this job URL");
		assertThat(applicationCount(u.id())).isEqualTo(1);
	}

	@Test
	void putIgnoresStatusField() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u, CREATE_JSON);

		MvcTestResult updated = send("PUT", "/api/v1/applications/" + id, u, """
				{"companyName":"Stripe","title":"Backend Engineer","status":"OFFER"}
				""");
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.status").isEqualTo("SAVED");
		assertThat(row(id).status()).isEqualTo("SAVED");
		assertThat(historyCount(id)).isEqualTo(1);
	}

	@Test
	void otherUsersApplicationIs404ForGetPutDelete() throws Exception {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long id = create(owner, CREATE_JSON);
		Row before = row(id);

		assertThat(mvc.get().uri("/api/v1/applications/" + id).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(send("PUT", "/api/v1/applications/" + id, other,
				"{\"companyName\":\"Hijack\",\"title\":\"Hijacked\"}"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.delete().uri("/api/v1/applications/" + id).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);

		assertThat(row(id)).isEqualTo(before);
		assertThat(historyCount(id)).isEqualTo(1);
		long hijackCompanies = jdbc.sql("SELECT count(*) FROM companies WHERE user_id = ?").param(other.id())
			.query(Long.class)
			.single();
		assertThat(hijackCompanies).isZero();
	}

	@Test
	void otherUsersResumeIdInBodyIs404() throws Exception {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		MvcTestResult resume = send("POST", "/api/v1/resumes", other, "{\"label\":\"Theirs\"}");
		long theirResume = ((Number) JsonPath.read(resume.getResponse().getContentAsString(), "$.id")).longValue();

		assertThat(send("POST", "/api/v1/applications", u,
				"{\"companyName\":\"Stripe\",\"title\":\"Backend\",\"resumeId\":" + theirResume + "}"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(applicationCount(u.id())).isZero();
	}

	@Test
	void invalidBodyIs400WithFieldErrors() throws Exception {
		TestUser u = testUsers.create();
		MvcTestResult invalid = send("POST", "/api/v1/applications", u, """
				{"companyName":"Stripe","title":"  ","jobUrl":"ftp://x","salaryMin":-1,"salaryCurrency":"US"}
				""");
		assertThat(invalid).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(invalid).bodyJson().extractingPath("$.errors[*].field").asArray()
			.containsExactlyInAnyOrder("title", "jobUrl", "salaryMin", "salaryCurrency");
		// The API keeps the constraint defaults, paired with the field name (page forms reword them).
		assertThat(invalid).bodyJson().extractingPath("$.errors[?(@.field == 'title')].message").asArray()
			.containsExactly("must not be blank");
		assertThat(invalid).bodyJson().extractingPath("$.errors[?(@.field == 'jobUrl')].message").asArray()
			.containsExactly("must be an http:// or https:// URL");

		MvcTestResult salaryRange = send("POST", "/api/v1/applications", u, """
				{"companyName":"Stripe","title":"Backend","salaryMin":200000,"salaryMax":100000}
				""");
		assertThat(salaryRange).hasStatus(HttpStatus.BAD_REQUEST)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(salaryRange).bodyJson().extractingPath("$.detail")
			.isEqualTo("Minimum salary cannot be greater than maximum salary");
		assertThat(applicationCount(u.id())).isZero();

		long id = create(u, CREATE_JSON);
		Row before = row(id);
		MvcTestResult invalidPut = send("PUT", "/api/v1/applications/" + id, u,
				"{\"companyName\":\"\",\"title\":\"Backend\",\"jobUrl\":\"ftp://x\"}");
		assertThat(invalidPut).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(invalidPut).bodyJson().extractingPath("$.errors[*].field").asArray()
			.containsExactlyInAnyOrder("companyName", "jobUrl");
		assertThat(row(id)).isEqualTo(before);
	}

}

package dev.parkerlemery.tracker.resumes;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ResumeApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	CompanyService companies;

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

	private long createResume(TestUser user, String label) throws Exception {
		MvcTestResult created = send("POST", "/api/v1/resumes", user,
				"{\"label\":\"" + label + "\",\"fileUrl\":\"https://drive.google.com/file/d/abc\"}");
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private long resumeCount(long userId) {
		return jdbc.sql("SELECT count(*) FROM resumes WHERE user_id = ?").param(userId).query(Long.class).single();
	}

	private long insertApplication(long userId, long resumeId) {
		long companyId = companies.findOrCreate(userId, "Stripe").getId();
		return jdbc.sql("""
				INSERT INTO applications (user_id, company_id, resume_id, title, status, last_status_change_at)
				VALUES (?, ?, ?, 'Backend Engineer', 'APPLIED', ?) RETURNING id
				""")
			.params(userId, companyId, resumeId, Timestamp.from(Instant.parse("2026-11-01T12:00:00Z")))
			.query(Long.class)
			.single();
	}

	@Test
	void resumeCrudRoundTrip() throws Exception {
		TestUser u = testUsers.create();

		MvcTestResult created = send("POST", "/api/v1/resumes", u,
				"{\"label\":\"  Backend 2026  \",\"fileUrl\":\"https://drive.google.com/file/d/abc\"}");
		assertThat(created).hasStatus(HttpStatus.CREATED);
		assertThat(created).bodyJson().extractingPath("$.label").isEqualTo("Backend 2026");
		assertThat(created).bodyJson().extractingPath("$.fileUrl").isEqualTo("https://drive.google.com/file/d/abc");
		assertThat(created).bodyJson().extractingPath("$.applicationCount").isEqualTo(0);
		long id = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();

		long applicationId = insertApplication(u.id(), id);

		MvcTestResult list = mvc.get().uri("/api/v1/resumes").with(apiAuth.bearer(u)).exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$[*].id").asArray().containsExactly((int) id);
		assertThat(list).bodyJson().extractingPath("$[0].applicationCount").isEqualTo(1);

		MvcTestResult updated = send("PUT", "/api/v1/resumes/" + id, u, "{\"label\":\"Backend v2\",\"fileUrl\":\"\"}");
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.label").isEqualTo("Backend v2");
		assertThat(updated).bodyJson().extractingPath("$.fileUrl").isNull();
		assertThat(updated).bodyJson().extractingPath("$.applicationCount").isEqualTo(1);

		// Changing only the case of its own label is not a conflict with itself.
		assertThat(send("PUT", "/api/v1/resumes/" + id, u, "{\"label\":\"BACKEND V2\"}")).hasStatusOk();

		assertThat(mvc.delete().uri("/api/v1/resumes/" + id).with(apiAuth.bearer(u))).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(resumeCount(u.id())).isZero();
		Long resumeId = jdbc.sql("SELECT resume_id FROM applications WHERE id = ?").param(applicationId)
			.query(Long.class)
			.optional()
			.orElse(null);
		assertThat(resumeId).isNull();
		assertThat(mvc.delete().uri("/api/v1/resumes/" + id).with(apiAuth.bearer(u))).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void duplicateLabelIs409() throws Exception {
		TestUser u = testUsers.create();
		createResume(u, "Backend");
		long other = createResume(u, "Frontend");

		MvcTestResult dupCreate = send("POST", "/api/v1/resumes", u, "{\"label\":\" backend \"}");
		assertThat(dupCreate).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(dupCreate).bodyJson().extractingPath("$.detail").isEqualTo("A resume labeled backend already exists");

		MvcTestResult dupRename = send("PUT", "/api/v1/resumes/" + other, u, "{\"label\":\"BACKEND\"}");
		assertThat(dupRename).hasStatus(HttpStatus.CONFLICT);
		assertThat(resumeCount(u.id())).isEqualTo(2);
		String label = jdbc.sql("SELECT label FROM resumes WHERE id = ?").param(other).query(String.class).single();
		assertThat(label).isEqualTo("Frontend");

		// Another user may use the same label.
		createResume(testUsers.create(), "Backend");
	}

	@Test
	void otherUsersResumeIs404OnUpdateAndDelete() throws Exception {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long id = createResume(owner, "Backend");

		assertThat(send("PUT", "/api/v1/resumes/" + id, other, "{\"label\":\"Hijacked\"}"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.delete().uri("/api/v1/resumes/" + id).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.get().uri("/api/v1/resumes").with(apiAuth.bearer(other))).bodyJson()
			.extractingPath("$")
			.asArray()
			.isEmpty();

		assertThat(resumeCount(owner.id())).isEqualTo(1);
		String label = jdbc.sql("SELECT label FROM resumes WHERE id = ?").param(id).query(String.class).single();
		assertThat(label).isEqualTo("Backend");
	}

	@Test
	void nonHttpFileUrlIs400() {
		TestUser u = testUsers.create();
		MvcTestResult result = send("POST", "/api/v1/resumes", u,
				"{\"label\":\"Backend\",\"fileUrl\":\"javascript:alert(1)\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("fileUrl");
		assertThat(resumeCount(u.id())).isZero();
	}

}

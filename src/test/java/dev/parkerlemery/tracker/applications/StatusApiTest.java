package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class StatusApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	private long create(TestUser user) throws Exception {
		MvcTestResult created = mvc.post()
			.uri("/api/v1/applications")
			.with(apiAuth.bearer(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"companyName":"Stripe","title":"Backend Engineer"}
					""")
			.exchange();
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private MvcTestResult patchStatus(TestUser user, long id, String json) {
		return mvc.patch()
			.uri("/api/v1/applications/" + id + "/status")
			.with(apiAuth.bearer(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
	}

	@Test
	void patchChangesStatusAndHistoryListsIt() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u);

		MvcTestResult patched = patchStatus(u, id, """
				{"status":"APPLIED","expectedStatus":"SAVED"}
				""");
		assertThat(patched).hasStatusOk();
		assertThat(patched).bodyJson().extractingPath("$.status").isEqualTo("APPLIED");
		assertThat(patched).bodyJson().extractingPath("$.appliedAt").isNotNull();

		MvcTestResult history = mvc.get().uri("/api/v1/applications/" + id + "/history").with(apiAuth.bearer(u))
			.exchange();
		assertThat(history).hasStatusOk();
		assertThat(history).bodyJson().extractingPath("$.length()").isEqualTo(2);
		assertThat(history).bodyJson().extractingPath("$[1].oldStatus").isEqualTo("SAVED");
		assertThat(history).bodyJson().extractingPath("$[1].newStatus").isEqualTo("APPLIED");
		assertThat(history).bodyJson().extractingPath("$[1].changedBy").isEqualTo("MANUAL");
		assertThat(history).bodyJson().extractingPath("$[1].correction").isEqualTo(false);
	}

	@Test
	void patchInvalidMoveIs409ProblemDetail() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u);

		MvcTestResult result = patchStatus(u, id, """
				{"status":"OFFER"}
				""");
		assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Can't move from SAVED to OFFER");
	}

	@Test
	void patchCorrectionAllowsAnyStatus() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u);

		MvcTestResult result = patchStatus(u, id, """
				{"status":"OFFER","correction":true}
				""");
		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("OFFER");
	}

	@Test
	void patchWithoutStatusIs400() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u);
		assertThat(patchStatus(u, id, "{}")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void undoEndpointWorks() throws Exception {
		TestUser u = testUsers.create();
		long id = create(u);
		assertThat(patchStatus(u, id, """
				{"status":"APPLIED"}
				""")).hasStatusOk();

		MvcTestResult undone = mvc.post().uri("/api/v1/applications/" + id + "/status/undo").with(apiAuth.bearer(u))
			.exchange();
		assertThat(undone).hasStatusOk();
		assertThat(undone).bodyJson().extractingPath("$.status").isEqualTo("SAVED");
		assertThat(undone).bodyJson().extractingPath("$.appliedAt").isNull();

		MvcTestResult again = mvc.post().uri("/api/v1/applications/" + id + "/status/undo").with(apiAuth.bearer(u))
			.exchange();
		assertThat(again).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(again).bodyJson().extractingPath("$.detail").isEqualTo("Nothing to undo");
	}

	@Test
	void historyOfOtherUsersApplicationIs404() throws Exception {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long id = create(owner);

		assertThat(mvc.get().uri("/api/v1/applications/" + id + "/history").with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(patchStatus(other, id, """
				{"status":"APPLIED"}
				""")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.post().uri("/api/v1/applications/" + id + "/status/undo").with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

}

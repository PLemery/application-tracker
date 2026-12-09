package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class InboxApiTest {

	private static final Instant TRACKED_AT = Instant.parse("2026-11-01T12:00:00Z");

	private static final Instant SENT_AT = Instant.parse("2026-11-20T15:30:00Z");

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	Clock clock;

	@Test
	void listsPendingAndGetsOne() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), app, new Long[] { app });

		MvcTestResult list = mvc.get().uri("/api/v1/inbox").with(apiAuth.bearer(u)).exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$.length()").isEqualTo(1);
		assertThat(list).bodyJson().extractingPath("$[0].id").isEqualTo((int) email);
		assertThat(list).bodyJson().extractingPath("$[0].state").isEqualTo("PENDING_REVIEW");
		assertThat(list).bodyJson().extractingPath("$[0].applicationLabel").isEqualTo("Lumora — Backend Engineer");
		assertThat(list).bodyJson().extractingPath("$[0].candidates[0].label").isEqualTo("Lumora — Backend Engineer");
		assertThat(list).bodyJson().extractingPath("$[0].candidates[0].status").isEqualTo("APPLIED");

		MvcTestResult one = mvc.get().uri("/api/v1/inbox/" + email).with(apiAuth.bearer(u)).exchange();
		assertThat(one).hasStatusOk();
		assertThat(one).bodyJson().extractingPath("$.subject").isEqualTo("Your application");
		assertThat(one).bodyJson().extractingPath("$.detectedStatus").isEqualTo("REJECTED");

		MvcTestResult handled = mvc.get().uri("/api/v1/inbox?tab=handled").with(apiAuth.bearer(u)).exchange();
		assertThat(handled).hasStatusOk();
		assertThat(handled).bodyJson().extractingPath("$.length()").isEqualTo(0);
		assertThat(mvc.get().uri("/api/v1/inbox?tab=nope").with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	void acceptDismissReopenEndpoints() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long first = pending(u.id(), app, null);
		long second = pending(u.id(), app, null);

		MvcTestResult accepted = accept(u, first, """
				{"applicationId":%d,"status":"REJECTED"}
				""".formatted(app));
		assertThat(accepted).hasStatusOk();
		assertThat(accepted).bodyJson().extractingPath("$.state").isEqualTo("ACCEPTED");
		assertThat(accepted).bodyJson().extractingPath("$.note").isEqualTo("Accepted: Moved to Rejected");

		assertThat(mvc.post().uri("/api/v1/inbox/" + second + "/dismiss").with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult reopened = mvc.post().uri("/api/v1/inbox/" + second + "/reopen").with(apiAuth.bearer(u))
			.exchange();
		assertThat(reopened).hasStatusOk();
		assertThat(reopened).bodyJson().extractingPath("$.state").isEqualTo("PENDING_REVIEW");

		MvcTestResult again = accept(u, first, """
				{"applicationId":%d}
				""".formatted(app));
		assertThat(again).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(again).bodyJson().extractingPath("$.detail").isEqualTo("This email was already handled");
	}

	@Test
	void acceptInvalidTransitionIs409AndEmailStaysPending() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.SAVED);
		long email = pending(u.id(), app, null);

		MvcTestResult result = accept(u, email, """
				{"applicationId":%d,"status":"OFFER"}
				""".formatted(app));
		assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Can't move from Saved to Offer");
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(applications.get(u.id(), app).status()).isEqualTo(ApplicationStatus.SAVED);
	}

	@Test
	void acceptOlderThanLatestChangeIs400WithMessage() {
		TestUser u = testUsers.create("UTC");
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		statuses.changeStatus(u.id(), app, ApplicationStatus.OA, Instant.parse("2026-11-25T12:00:00Z"), null);
		long email = pending(u.id(), app, null);

		MvcTestResult result = accept(u, email, """
				{"applicationId":%d,"status":"REJECTED"}
				""".formatted(app));
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.detail")
			.isEqualTo("This email is older than the application's latest change (Nov 25, 2026), so it can't "
					+ "change the status. Accept it with no status change instead.");
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void acceptBodyNeedsExactlyOneTargetAndValidFields() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), null, null);

		assertThat(accept(u, email, "{}")).hasStatus(HttpStatus.BAD_REQUEST)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(accept(u, email, """
				{"applicationId":%d,"newCompanyName":"Quillstone","newTitle":"Data Engineer"}
				""".formatted(app))).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(accept(u, email, """
				{"newCompanyName":"Quillstone"}
				""")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(accept(u, email, """
				{"newCompanyName":"%s","newTitle":"Data Engineer"}
				""".formatted("x".repeat(201)))).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(accept(u, email, """
				{"applicationId":%d,"status":"NOPE"}
				""".formatted(app))).hasStatus(HttpStatus.BAD_REQUEST);

		MvcTestResult created = accept(u, email, """
				{"newCompanyName":"Quillstone","newTitle":"Data Engineer"}
				""");
		assertThat(created).hasStatusOk();
		assertThat(created).bodyJson().extractingPath("$.applicationLabel").isEqualTo("Quillstone — Data Engineer");
	}

	@Test
	void otherUsersEmailIs404OnEveryEndpoint() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long app = track(owner.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(owner.id(), app, null);
		long dismissed = pending(owner.id(), app, null);
		assertThat(mvc.post().uri("/api/v1/inbox/" + dismissed + "/dismiss").with(apiAuth.bearer(owner)))
			.hasStatus(HttpStatus.NO_CONTENT);
		long othersApp = track(other.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);

		assertNotFound(mvc.get().uri("/api/v1/inbox/" + email).with(apiAuth.bearer(other)).exchange());
		assertNotFound(accept(other, email, """
				{"applicationId":%d,"status":"REJECTED"}
				""".formatted(othersApp)));
		assertNotFound(mvc.post().uri("/api/v1/inbox/" + email + "/dismiss").with(apiAuth.bearer(other)).exchange());
		assertNotFound(
				mvc.post().uri("/api/v1/inbox/" + dismissed + "/reopen").with(apiAuth.bearer(other)).exchange());
		assertNotFound(mvc.get().uri("/api/v1/inbox/999999999").with(apiAuth.bearer(other)).exchange());

		MvcTestResult list = mvc.get().uri("/api/v1/inbox").with(apiAuth.bearer(other)).exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$.length()").isEqualTo(0);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(emails.findById(dismissed).orElseThrow().getState()).isEqualTo(InboundEmailState.DISMISSED);
	}

	@Test
	void otherUsersApplicationIdInAcceptIs404() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long othersApp = track(other.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), null, null);

		assertNotFound(accept(u, email, """
				{"applicationId":%d,"status":"REJECTED"}
				""".formatted(othersApp)));
		assertNotFound(accept(u, email, """
				{"applicationId":%d}
				""".formatted(othersApp)));
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(applications.get(other.id(), othersApp).status()).isEqualTo(ApplicationStatus.APPLIED);
	}

	@Test
	void unauthenticatedApiIs401() {
		long email = pending(testUsers.create().id(), null, null);

		assertThat(mvc.get().uri("/api/v1/inbox")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.get().uri("/api/v1/inbox/" + email)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.post().uri("/api/v1/inbox/" + email + "/accept").contentType(MediaType.APPLICATION_JSON)
			.content("{\"newCompanyName\":\"A\",\"newTitle\":\"B\"}")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.post().uri("/api/v1/inbox/" + email + "/dismiss")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.post().uri("/api/v1/inbox/" + email + "/reopen")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void senderRulesFromDismissAndAcceptAreListedAndRemoved() {
		TestUser u = testUsers.create();
		long dismissed = pending(u.id(), null, null);
		long accepted = pending(u.id(), null, null);

		assertThat(mvc.post().uri("/api/v1/inbox/" + dismissed + "/dismiss?ignoreSender=true")
			.with(apiAuth.bearer(u))).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult list = mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(u)).exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$.length()").isEqualTo(1);
		assertThat(list).bodyJson().extractingPath("$[0].fromAddress").isEqualTo("jobs@lumora.example");
		assertThat(list).bodyJson().extractingPath("$[0].fromName").isEqualTo("Lumora Recruiting");
		assertThat(list).bodyJson().extractingPath("$[0].action").isEqualTo("IGNORE");

		assertThat(accept(u, accepted, """
				{"newCompanyName":"Lumora","newTitle":"Backend Engineer","trustSender":true}
				""")).hasStatusOk();
		MvcTestResult replaced = mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(u)).exchange();
		assertThat(replaced).bodyJson().extractingPath("$.length()").isEqualTo(1);
		assertThat(replaced).bodyJson().extractingPath("$[0].action").isEqualTo("TRUST");

		long ruleId = ((Number) com.jayway.jsonpath.JsonPath.read(body(replaced), "$[0].id")).longValue();
		assertThat(mvc.delete().uri("/api/v1/inbox/sender-rules/" + ruleId).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(u))).bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(0);
	}

	@Test
	void otherUsersSenderRuleIs404() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long email = pending(owner.id(), null, null);
		assertThat(mvc.post().uri("/api/v1/inbox/" + email + "/dismiss?ignoreSender=true")
			.with(apiAuth.bearer(owner))).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult list = mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(owner)).exchange();
		long ruleId = ((Number) com.jayway.jsonpath.JsonPath.read(body(list), "$[0].id")).longValue();

		assertNotFound(mvc.delete().uri("/api/v1/inbox/sender-rules/" + ruleId).with(apiAuth.bearer(other)).exchange());
		assertThat(mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(other))).bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(0);
		assertThat(mvc.get().uri("/api/v1/inbox/sender-rules").with(apiAuth.bearer(owner))).bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(1);
		assertThat(mvc.get().uri("/api/v1/inbox/sender-rules")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	private static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (java.io.UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private void assertNotFound(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	private MvcTestResult accept(TestUser user, long emailId, String json) {
		return mvc.post()
			.uri("/api/v1/inbox/" + emailId + "/accept")
			.with(apiAuth.bearer(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
	}

	private long track(long userId, String company, String title, ApplicationStatus status) {
		return applications.create(userId, new CreateApplicationCommand(company, title, null, null, null, null, null,
				null, null, null, null, null, status, TRACKED_AT)).id();
	}

	private long pending(long userId, Long appId, Long[] candidates) {
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", "jobs@lumora.example",
				"Lumora Recruiting", "Your application", SENT_AT, "Thanks for your interest.", false);
		InboundEmail e = new InboundEmail(userId, m, clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.REJECTED, new BigDecimal("0.85"),
				"test-rule", "Lumora", "Backend Engineer", appId, candidates, EmailProcessor.NOTE_UNSURE,
				clock.instant());
		return emails.saveAndFlush(e).getId();
	}

}

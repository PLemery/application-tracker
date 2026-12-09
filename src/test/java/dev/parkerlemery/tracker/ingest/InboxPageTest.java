package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.ApplicationStatusService;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class InboxPageTest {

	private static final Instant TRACKED_AT = Instant.parse("2026-11-01T12:00:00Z");

	private static final Instant SENT_AT = Instant.parse("2026-11-20T15:30:00Z");

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	InboundEmailRepository emails;

	@Autowired
	InboxService inbox;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	SenderRuleRepository senderRules;

	@Autowired
	org.springframework.jdbc.core.simple.JdbcClient jdbc;

	@Autowired
	Clock clock;

	@Test
	void inboxListsPendingOldestFirst() {
		TestUser u = testUsers.create("UTC");
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long other = track(u.id(), "Quillstone", "Data Engineer", ApplicationStatus.APPLIED);
		long newer = pending(u.id(), "Newer email", SENT_AT, null, new Long[] { app });
		long older = pending(u.id(), "Older email", SENT_AT.minusSeconds(86_400), null, new Long[] { app });
		// Handled emails stay off the review tab.
		long dismissed = pending(u.id(), "Dismissed email", SENT_AT, null, null);
		inbox.dismiss(u.id(), dismissed);

		MvcTestResult page = get(u, "/inbox");
		assertThat(page).hasStatusOk();
		String body = body(page);
		assertThat(body.indexOf("Older email")).isPositive().isLessThan(body.indexOf("Newer email"));
		assertThat(body).doesNotContain("Dismissed email")
			.contains("id=\"inbox-item-" + older + "\"")
			.contains("id=\"inbox-item-" + newer + "\"")
			.contains("Lumora Recruiting")
			.contains("jobs@lumora.example")
			.contains("Nov 20, 2026, 3:30 PM")
			.contains("85%")
			.contains("Not sure what this email means")
			.containsPattern("<span[^>]*class=\"app-badge status-rejected\"[^>]*>Rejected</span>")
			.containsPattern("<details[^>]*>\\s*<summary>Email text</summary>\\s*<p class=\"app-pre-wrap\">"
					+ "Thanks for your interest.</p>")
			.contains("Apply to an application")
			.contains("Create a new application")
			.contains("action=\"/inbox/" + older + "/accept\"")
			.contains("hx-post=\"/inbox/" + older + "/accept\"")
			.contains("action=\"/inbox/" + older + "/dismiss\"")
			// The suggested candidate is first and selected; every application is offered after it.
			.containsPattern("<optgroup label=\"Suggested\">\\s*<option value=\"" + app
					+ "\" selected=\"selected\">Lumora — Backend Engineer</option>")
			.containsPattern("<optgroup label=\"All applications\">\\s*<option value=\"" + other
					+ "\">Quillstone — Data Engineer</option>")
			// Status preset to the detected status; "" means no change.
			.contains("<option value=\"\">No status change</option>")
			.containsPattern("<option value=\"REJECTED\" selected=\"selected\">Rejected</option>")
			// The create form is preset from the extraction.
			.containsPattern("<input[^>]*name=\"newCompanyName\"[^>]*value=\"Lumora\"")
			.containsPattern("<input[^>]*name=\"newTitle\"[^>]*value=\"Backend Engineer\"")
			.contains("<a href=\"/inbox\" aria-current=\"page\">Inbox")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");

		MvcTestResult empty = get(testUsers.create(), "/inbox");
		assertThat(empty).hasStatusOk();
		assertThat(empty).bodyText().contains("Nothing to review. New emails are checked every 30 minutes.");
	}

	@Test
	void handledTabShowsOutcomes() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long accepted = pending(u.id(), "Accepted email", SENT_AT, app, null);
		inbox.accept(u.id(), accepted, new AcceptCommand(app, ApplicationStatus.REJECTED, null, null));
		long dismissed = pending(u.id(), "Dismissed email", SENT_AT, null, null);
		inbox.dismiss(u.id(), dismissed);
		long stillPending = pending(u.id(), "Pending email", SENT_AT, null, null);

		MvcTestResult page = get(u, "/inbox?tab=handled");
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.contains("Accepted email")
			.contains("Accepted: Moved to Rejected")
			.containsPattern("<a href=\"/applications/" + app + "\">Lumora — Backend Engineer</a>")
			.contains("Dismissed email")
			.contains("action=\"/inbox/" + dismissed + "/reopen\"")
			.doesNotContain("action=\"/inbox/" + accepted + "/reopen\"")
			.doesNotContain("Pending email")
			.doesNotContain("id=\"inbox-item-" + stillPending + "\"");

		// Reopen sends it back to review (htmx: a one-line result in place of the row).
		MvcTestResult reopened = htmxPost(u, "/inbox/" + dismissed + "/reopen", Map.of());
		assertThat(reopened).hasStatusOk();
		assertThat(reopened).bodyText().doesNotContain("<html").contains("Moved back to review.");
		assertThat(emails.findById(dismissed).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void acceptFormMovesStatusAndShowsUndo() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), "Your application", SENT_AT, null, new Long[] { app });

		MvcTestResult result = htmxPost(u, "/inbox/" + email + "/accept",
				Map.of("applicationId", String.valueOf(app), "status", "REJECTED"));
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.doesNotContain("<html")
			.contains("id=\"inbox-item-" + email + "\"")
			.contains("Moved Lumora — Backend Engineer to Rejected.")
			.contains("<a href=\"/applications/" + app + "\">")
			.contains("action=\"/applications/" + app + "/status/undo\"")
			// The nav count drops out of band.
			.containsPattern("<span[^>]*id=\"nav-inbox-count\"[^>]*hx-swap-oob=\"true\"[^>]*></span>");
		assertThat(applications.get(u.id(), app).status()).isEqualTo(ApplicationStatus.REJECTED);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.ACCEPTED);

		// Accepting with no status change links it and offers no Undo.
		long linked = pending(u.id(), "Another", SENT_AT.plusSeconds(60), null, null);
		MvcTestResult link = htmxPost(u, "/inbox/" + linked + "/accept",
				Map.of("applicationId", String.valueOf(app), "status", ""));
		assertThat(link).hasStatusOk();
		assertThat(link).bodyText().contains("Linked to Lumora — Backend Engineer.").doesNotContain("/status/undo");

		// A new application from the create form.
		long created = pending(u.id(), "Hello", SENT_AT, null, null);
		MvcTestResult create = htmxPost(u, "/inbox/" + created + "/accept",
				Map.of("newCompanyName", "Quillstone", "newTitle", "Data Engineer", "status", "APPLIED"));
		assertThat(create).hasStatusOk();
		assertThat(create).bodyText().contains("Created Quillstone — Data Engineer.");

		// Errors keep the form and show the service's message with its real code.
		long saved = track(u.id(), "Pinegrove", "SRE", ApplicationStatus.SAVED);
		long bad = pending(u.id(), "Offer?", SENT_AT, null, null);
		MvcTestResult conflict = htmxPost(u, "/inbox/" + bad + "/accept",
				Map.of("applicationId", String.valueOf(saved), "status", "OFFER"));
		assertThat(conflict).hasStatus(HttpStatus.CONFLICT);
		assertThat(conflict).bodyText()
			.containsPattern("role=\"alert\"[^>]*>Can&#39;t move from Saved to Offer<")
			.contains("action=\"/inbox/" + bad + "/accept\"");
		MvcTestResult noTarget = htmxPost(u, "/inbox/" + bad + "/accept",
				Map.of("applicationId", "", "status", "OFFER"));
		assertThat(noTarget).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(noTarget).bodyText().contains("Choose an application, or give a company and title for a new one");
		assertThat(emails.findById(bad).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
	}

	@Test
	void acceptWithoutHtmxRedirectsWithFlash() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), "Your application", SENT_AT, null, null);
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = post(u, "/inbox/" + email + "/accept",
				Map.of("applicationId", String.valueOf(app), "status", "REJECTED"), false, session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/inbox");
		assertThat(mvc.get().uri("/inbox").with(PageAuth.as(u)).session(session).exchange()).bodyText()
			.contains("Moved Lumora — Backend Engineer to Rejected.");

		// A second accept is a 409; without htmx it is an error flash.
		MockHttpSession again = new MockHttpSession();
		assertThat(post(u, "/inbox/" + email + "/accept", Map.of("applicationId", String.valueOf(app)), false, again))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/inbox");
		assertThat(mvc.get().uri("/inbox").with(PageAuth.as(u)).session(again).exchange()).bodyText()
			.containsPattern("class=\"app-flash-error\"[^>]*>This email was already handled<");

		// Dismiss without htmx: also a redirect with a flash.
		long other = pending(u.id(), "Spam-ish", SENT_AT, null, null);
		MockHttpSession dismissSession = new MockHttpSession();
		assertThat(post(u, "/inbox/" + other + "/dismiss", Map.of(), false, dismissSession))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/inbox");
		assertThat(mvc.get().uri("/inbox").with(PageAuth.as(u)).session(dismissSession).exchange()).bodyText()
			.contains("Email dismissed.");
		assertThat(emails.findById(other).orElseThrow().getState()).isEqualTo(InboundEmailState.DISMISSED);
	}

	@Test
	void acceptWithoutCsrfIs403() {
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(u.id(), "Your application", SENT_AT, null, null);

		assertThat(mvc.post().uri("/inbox/" + email + "/accept").with(PageAuth.as(u))
			.param("applicationId", String.valueOf(app)).param("status", "REJECTED"))
			.hasStatus(HttpStatus.FORBIDDEN);
		assertThat(mvc.post().uri("/inbox/" + email + "/dismiss").with(PageAuth.as(u)))
			.hasStatus(HttpStatus.FORBIDDEN);
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(applications.get(u.id(), app).status()).isEqualTo(ApplicationStatus.APPLIED);
	}

	@Test
	void otherUsersItemIs404() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long app = track(owner.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		long email = pending(owner.id(), "Secret subject", SENT_AT, app, null);
		long dismissed = pending(owner.id(), "Dismissed", SENT_AT, null, null);
		inbox.dismiss(owner.id(), dismissed);
		long othersApp = track(other.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);

		assertThat(get(other, "/inbox/" + email)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(other, "/inbox/" + email + "/accept",
				Map.of("applicationId", String.valueOf(othersApp), "status", "REJECTED"), false, null))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(htmxPost(other, "/inbox/" + email + "/accept",
				Map.of("applicationId", String.valueOf(othersApp), "status", "REJECTED")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(other, "/inbox/" + email + "/dismiss", Map.of(), false, null))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(other, "/inbox/" + dismissed + "/reopen", Map.of(), false, null))
			.hasStatus(HttpStatus.NOT_FOUND);
		// Pointing the owner's email at someone else's application is a 404 too.
		assertThat(post(owner, "/inbox/" + email + "/accept",
				Map.of("applicationId", String.valueOf(othersApp), "status", "REJECTED"), false, null))
			.hasStatus(HttpStatus.NOT_FOUND);

		assertThat(get(other, "/inbox")).bodyText().doesNotContain("Secret subject");
		assertThat(get(owner, "/inbox/" + email)).hasStatusOk().bodyText().contains("Secret subject");
		assertThat(emails.findById(email).orElseThrow().getState()).isEqualTo(InboundEmailState.PENDING_REVIEW);
		assertThat(emails.findById(dismissed).orElseThrow().getState()).isEqualTo(InboundEmailState.DISMISSED);
		assertThat(applications.get(other.id(), othersApp).status()).isEqualTo(ApplicationStatus.APPLIED);
	}

	@Test
	void htmlInSubjectAndBodyIsEscaped() {
		TestUser u = testUsers.create();
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", "x@evil.example",
				"<b>Evil</b>", "<script>alert(1)</script>", SENT_AT, "<img src=x onerror=alert(2)>", false);
		InboundEmail e = new InboundEmail(u.id(), m, clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.UNKNOWN, new BigDecimal("0.40"), "test-rule",
				"<i>Co</i>", "<u>Title</u>", null, null, "<em>note</em>", clock.instant());
		long id = emails.saveAndFlush(e).getId();

		for (String uri : new String[] { "/inbox", "/inbox/" + id }) {
			MvcTestResult page = get(u, uri);
			assertThat(page).hasStatusOk();
			assertThat(page).bodyText()
				.contains("&lt;script&gt;alert(1)&lt;/script&gt;")
				.doesNotContain("<script>alert(1)</script>")
				.contains("&lt;img src=x onerror=alert(2)&gt;")
				.doesNotContain("<img src=x")
				.contains("&lt;b&gt;Evil&lt;/b&gt;")
				.contains("&lt;em&gt;note&lt;/em&gt;")
				.contains("value=\"&lt;i&gt;Co&lt;/i&gt;\"")
				.doesNotContain("<i>Co</i>");
		}
	}

	@Test
	void navShowsPendingCount() {
		TestUser u = testUsers.create();
		assertThat(get(u, "/applications")).bodyText()
			.containsPattern("<a href=\"/inbox\">Inbox\\s*<span[^>]*id=\"nav-inbox-count\"[^>]*></span></a>");

		pending(u.id(), "One", SENT_AT, null, null);
		pending(u.id(), "Two", SENT_AT, null, null);
		long dismissed = pending(u.id(), "Three", SENT_AT, null, null);
		inbox.dismiss(u.id(), dismissed);

		assertThat(get(u, "/applications")).bodyText()
			.containsPattern("<a href=\"/inbox\">Inbox\\s*<span[^>]*id=\"nav-inbox-count\"[^>]*>2</span></a>");
		// Another user's emails don't count.
		assertThat(get(testUsers.create(), "/dashboard")).bodyText()
			.containsPattern("<span[^>]*id=\"nav-inbox-count\"[^>]*></span>");
	}

	@Test
	void dismissAndAcceptFormsOfferToRememberTheSender() {
		TestUser u = testUsers.create();
		long dismissed = pending(u.id(), "Dismiss me", SENT_AT, null, null);
		long accepted = pending(u.id(), "Accept me", SENT_AT, null, null);

		MvcTestResult page = get(u, "/inbox");
		assertThat(page).bodyText()
			.contains("Always ignore emails from Lumora Recruiting &lt;jobs@lumora.example&gt;")
			.contains("Trust Lumora Recruiting &lt;jobs@lumora.example&gt; as a job sender")
			.containsPattern("<input type=\"checkbox\" name=\"ignoreSender\" value=\"true\"")
			.containsPattern("<input type=\"checkbox\" name=\"trustSender\" value=\"true\"");

		assertThat(htmxPost(u, "/inbox/" + dismissed + "/dismiss", Map.of("ignoreSender", "true"))).hasStatusOk();
		assertThat(htmxPost(u, "/inbox/" + accepted + "/accept",
				Map.of("newCompanyName", "Lumora", "newTitle", "Backend Engineer", "trustSender", "true")))
			.hasStatusOk();

		assertThat(inbox.senderRules(u.id())).singleElement()
			.satisfies(r -> assertThat(r.action()).isEqualTo(SenderRuleAction.TRUST));
	}

	@Test
	void senderRuleNameWithMarkupIsEscaped() {
		TestUser u = testUsers.create();
		senderRules.upsert(u.id(), "x@evil.example", "<b>Evil</b>", SenderRuleAction.IGNORE, clock.instant());

		MvcTestResult page = get(u, "/inbox?tab=handled");
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.contains("Sender rules")
			.contains("&lt;b&gt;Evil&lt;/b&gt;")
			.doesNotContain("<b>Evil</b>")
			.contains("x@evil.example");
	}

	@Test
	void removeRuleFromHandledTab() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		senderRules.upsert(u.id(), "news@acme.example", "Acme", SenderRuleAction.IGNORE, clock.instant());
		long ruleId = inbox.senderRules(u.id()).getFirst().id();

		MvcTestResult page = get(u, "/inbox?tab=handled");
		assertThat(page).bodyText()
			.contains("id=\"sender-rule-" + ruleId + "\"")
			.contains("action=\"/inbox/sender-rules/" + ruleId + "/delete\"")
			.contains("hx-post=\"/inbox/sender-rules/" + ruleId + "/delete\"")
			.contains("name=\"_csrf\"")
			.contains("Ignore");
		assertThat(get(u, "/inbox")).bodyText().doesNotContain("Sender rules");

		// Another user's rule is a 404, and CSRF is required.
		assertThat(htmxPost(other, "/inbox/sender-rules/" + ruleId + "/delete", Map.of()))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.post().uri("/inbox/sender-rules/" + ruleId + "/delete").with(PageAuth.as(u)))
			.hasStatus(HttpStatus.FORBIDDEN);
		assertThat(inbox.senderRules(u.id())).hasSize(1);

		MvcTestResult removed = htmxPost(u, "/inbox/sender-rules/" + ruleId + "/delete", Map.of());
		assertThat(removed).hasStatusOk();
		assertThat(removed).bodyText().doesNotContain("<html").doesNotContain("news@acme.example");
		assertThat(inbox.senderRules(u.id())).isEmpty();

		// Without htmx: a redirect back to the handled tab.
		senderRules.upsert(u.id(), "news@acme.example", "Acme", SenderRuleAction.IGNORE, clock.instant());
		long again = inbox.senderRules(u.id()).getFirst().id();
		assertThat(post(u, "/inbox/sender-rules/" + again + "/delete", Map.of(), false, null))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/inbox?tab=handled");
		assertThat(inbox.senderRules(u.id())).isEmpty();
	}

	@Test
	void falsyLookingTextFromEmailsIsStillShown() {
		// Thymeleaf reads "no", "off" and "false" as false in a bare th:if: a sender or note with that text must show.
		TestUser u = testUsers.create();
		long app = track(u.id(), "Lumora", "Backend Engineer", ApplicationStatus.APPLIED);
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", "no@sender.example", "no",
				"Hello", SENT_AT, "Body", false);
		InboundEmail e = new InboundEmail(u.id(), m, clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.UNKNOWN, new BigDecimal("0.40"), "test-rule",
				null, null, app, null, "off", clock.instant());
		long id = emails.saveAndFlush(e).getId();

		for (String uri : new String[] { "/inbox", "/inbox/" + id }) {
			assertThat(get(u, uri)).bodyText()
				.containsPattern("<span>no</span>\\s*<span class=\"app-muted\">no@sender.example</span>")
				.containsPattern("<p class=\"app-muted\">off</p>");
		}

		inbox.dismiss(u.id(), id);
		jdbc.sql("UPDATE inbound_emails SET note = 'false' WHERE id = ?").param(id).update();
		assertThat(get(u, "/inbox?tab=handled")).bodyText().containsPattern("<span>false</span>");
		assertThat(get(u, "/applications/" + app)).bodyText()
			.containsPattern("<p class=\"app-muted app-item-note\">false</p>");
	}

	private MvcTestResult get(TestUser u, String uri) {
		return mvc.get().uri(uri).with(PageAuth.as(u)).exchange();
	}

	private MvcTestResult htmxPost(TestUser u, String uri, Map<String, String> params) {
		return post(u, uri, params, true, null);
	}

	private MvcTestResult post(TestUser u, String uri, Map<String, String> params, boolean htmx,
			MockHttpSession session) {
		MockMvcRequestBuilder request = mvc.post().uri(uri).with(PageAuth.as(u)).with(csrf());
		if (htmx) {
			request = request.header("HX-Request", "true");
		}
		if (session != null) {
			request = request.session(session);
		}
		params.forEach(request::param);
		return request.exchange();
	}

	private static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private long track(long userId, String company, String title, ApplicationStatus status) {
		return applications.create(userId, new CreateApplicationCommand(company, title, null, null, null, null, null,
				null, null, null, null, null, status, TRACKED_AT)).id();
	}

	private long pending(long userId, String subject, Instant sentAt, Long appId, Long[] candidates) {
		EmailMessage m = new EmailMessage("<" + UUID.randomUUID() + "@test.local>", "jobs@lumora.example",
				"Lumora Recruiting", subject, sentAt, "Thanks for your interest.", false);
		InboundEmail e = new InboundEmail(userId, m, clock.instant());
		e.recordOutcome(InboundEmailState.PENDING_REVIEW, DetectedStatus.REJECTED, new BigDecimal("0.85"),
				"test-rule", "Lumora", "Backend Engineer", appId, candidates, EmailProcessor.NOTE_UNSURE,
				clock.instant());
		return emails.saveAndFlush(e).getId();
	}

}

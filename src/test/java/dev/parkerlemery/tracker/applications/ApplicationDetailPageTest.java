package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.ingest.AcceptCommand;
import dev.parkerlemery.tracker.ingest.InboxService;
import dev.parkerlemery.tracker.common.ApiExceptionHandler;
import dev.parkerlemery.tracker.companies.ContactRequest;
import dev.parkerlemery.tracker.companies.ContactService;
import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationDetailPageTest {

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
	ContactService contacts;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	InboxService inbox;

	private long create(TestUser u, ApplicationStatus status) {
		return create(u, status, null, null, null, null, null);
	}

	private long create(TestUser u, ApplicationStatus status, Integer min, Integer max, String currency,
			SalaryPeriod period, String notes) {
		String jobUrl = "https://stripe.com/jobs/" + UUID.randomUUID();
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", jobUrl, "Remote", FoundVia.REFERRAL,
				null, min, max, currency, period, notes, "The <i>posting</i>", status, null);
		return applications.create(u.id(), cmd).id();
	}

	private MvcTestResult get(TestUser u, String uri) {
		return mvc.get().uri(uri).with(PageAuth.as(u)).exchange();
	}

	private MvcTestResult post(TestUser u, String uri, Map<String, String> params) {
		return post(u, uri, params, false, null);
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

	private long historyCount(long appId) {
		return jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = :id").param("id", appId)
			.query(Long.class)
			.single();
	}

	private long count(String sql, long id) {
		return jdbc.sql(sql).param("id", id).query(Long.class).single();
	}

	private static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The {@code <li>} of one timeline row. */
	private static String timelineRow(String body, long changeId) {
		Matcher m = Pattern.compile("<li[^>]*id=\"change-" + changeId + "\".*?</li>", Pattern.DOTALL).matcher(body);
		assertThat(m.find()).as("timeline row %d", changeId).isTrue();
		return m.group();
	}

	private static int occurrences(String body, String needle) {
		return body.split(Pattern.quote(needle), -1).length - 1;
	}

	@Test
	void showsOnlyAllowedTransitionButtons() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);

		MvcTestResult page = get(u, "/applications/" + id);
		assertThat(page).hasStatusOk();
		String body = body(page);
		for (String allowed : List.of("OA", "INTERVIEW", "OFFER", "REJECTED", "GHOSTED", "WITHDRAWN")) {
			assertThat(body).containsPattern("<button[^>]*name=\"status\"[^>]*value=\"" + allowed + "\"");
		}
		assertThat(body).doesNotContainPattern("<button[^>]*name=\"status\"[^>]*value=\"SAVED\"")
			.doesNotContainPattern("<button[^>]*name=\"status\"[^>]*value=\"APPLIED\"")
			.containsPattern("<input[^>]*type=\"hidden\"[^>]*name=\"expectedStatus\"[^>]*value=\"APPLIED\"")
			.contains("When did this happen?")
			.containsPattern("<input[^>]*type=\"date\"[^>]*name=\"statusDate\"[^>]*value=\"" + LocalDate.now(NEW_YORK)
					+ "\"")
			.contains("Fix status")
			.contains("action=\"/applications/" + id + "/status/correct\"")
			.contains("hx-post=\"/applications/" + id + "/status\"")
			.containsPattern("<a[^>]*href=\"https://stripe.com/jobs/[0-9a-f-]+\"[^>]*rel=\"noopener noreferrer\"[^>]*target=\"_blank\"")
			.contains("id=\"status-panel\"")
			// Only htmx responses update the badge out of band.
			.doesNotContain("hx-swap-oob")
			// htmx swaps 400/409/422 so panel errors are visible (layout's htmx-config).
			.contains("{\"code\":\"^(400|409|422)$\",\"swap\":true,\"error\":false}")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");
	}

	@Test
	void htmxStatusChangeReturnsStatusPanelFragment() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);

		MvcTestResult result = htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "INTERVIEW", "expectedStatus", "APPLIED", "statusDate", ""));
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.startsWith("<section")
			.contains("id=\"status-panel\"")
			.doesNotContain("<html")
			.doesNotContain("<nav")
			// The header badge is updated out of band.
			.containsPattern("<span[^>]*id=\"status-badge\"[^>]*hx-swap-oob=\"true\"[^>]*>Interview</span>")
			.containsPattern("<input[^>]*name=\"expectedStatus\"[^>]*value=\"INTERVIEW\"")
			.contains("Applied → Interview");
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.INTERVIEW);
	}

	@Test
	void htmxMoveToAppliedUpdatesTheAppliedDateOutOfBand() {
		TestUser u = testUsers.create("America/New_York");
		long id = create(u, ApplicationStatus.SAVED);
		assertThat(get(u, "/applications/" + id)).bodyText()
			.containsPattern("<div id=\"applied-fact\" class=\"app-facts-group\">\\s*</div>");

		MvcTestResult result = htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "APPLIED", "expectedStatus", "SAVED", "statusDate", ""));

		String today = LocalDate.now(NEW_YORK).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US));
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.containsPattern("<div id=\"applied-fact\"[^>]*hx-swap-oob=\"true\"[^>]*>\\s*<dt>Applied</dt>\\s*"
					+ "<dd>" + today + "</dd>\\s*</div>");
	}

	@Test
	void plainStatusChangeRedirectsWithFlash() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = post(u, "/applications/" + id + "/status",
				Map.of("status", "OA", "expectedStatus", "APPLIED", "statusDate", ""), false, session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.status()).isEqualTo(ApplicationStatus.OA);

		MvcTestResult page = mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange();
		assertThat(page).bodyText().contains("Status changed to OA");
	}

	@Test
	void staleExpectedStatusShowsErrorInPanel() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);

		MvcTestResult result = htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "OA", "expectedStatus", "SAVED", "statusDate", ""));
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(result).bodyText()
			.contains("id=\"status-panel\"")
			.containsPattern("role=\"alert\"[^>]*>This application is now Applied. Reload and try again.<")
			.doesNotContain("<html")
			// The panel shows the true current state, so the next click works.
			.containsPattern("<input[^>]*name=\"expectedStatus\"[^>]*value=\"APPLIED\"");
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.APPLIED);
		assertThat(historyCount(id)).isOne();

		// Without htmx: back to the page with the error as a flash.
		MockHttpSession session = new MockHttpSession();
		MvcTestResult plain = post(u, "/applications/" + id + "/status",
				Map.of("status", "OA", "expectedStatus", "SAVED"), false, session);
		assertThat(plain).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		assertThat(mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange()).bodyText()
			.contains("This application is now Applied. Reload and try again.");
	}

	/**
	 * Simulates a concurrent save deterministically: while the status service is inside its
	 * transaction (after its read, before the application row is written), a trigger on the new
	 * history row bumps the application's {@code version}, so the write loses the optimistic lock.
	 * Scoped to one application id; the bump rolls back with the transaction.
	 */
	private void bumpVersionOnNextHistoryInsert(long appId, Runnable body) {
		String fn = "test_bump_version_" + appId;
		jdbc.sql("CREATE FUNCTION " + fn + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
				+ "UPDATE applications SET version = version + 1 WHERE id = NEW.application_id; RETURN NEW; END $$")
			.update();
		jdbc.sql("CREATE TRIGGER " + fn + " BEFORE INSERT ON status_history FOR EACH ROW WHEN (NEW.application_id = "
				+ appId + ") EXECUTE FUNCTION " + fn + "()").update();
		try {
			body.run();
		}
		finally {
			jdbc.sql("DROP TRIGGER " + fn + " ON status_history").update();
			jdbc.sql("DROP FUNCTION " + fn + "()").update();
		}
	}

	@Test
	void concurrentStatusChangeIs409InPanelNot500() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		MockHttpSession session = new MockHttpSession();

		bumpVersionOnNextHistoryInsert(id, () -> {
			MvcTestResult htmx = htmxPost(u, "/applications/" + id + "/status",
					Map.of("status", "OA", "expectedStatus", "APPLIED", "statusDate", ""));
			assertThat(htmx).hasStatus(HttpStatus.CONFLICT);
			assertThat(htmx).bodyText()
				.contains("id=\"status-panel\"")
				.containsPattern("role=\"alert\"[^>]*>" + Pattern.quote(ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL) + "<")
				.doesNotContain("<html");

			MvcTestResult plain = post(u, "/applications/" + id + "/status/correct", Map.of("status", "OFFER"), false,
					session);
			assertThat(plain).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		});

		assertThat(historyCount(id)).isOne();
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.APPLIED);
		assertThat(mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange()).bodyText()
			.contains(ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL);
	}

	@Test
	void futureOrDisallowedStatusChangeShowsErrorInPanel() {
		TestUser u = testUsers.create("America/New_York");
		long id = create(u, ApplicationStatus.APPLIED);

		MvcTestResult future = htmxPost(u, "/applications/" + id + "/status", Map.of("status", "OA",
				"expectedStatus", "APPLIED", "statusDate", LocalDate.now(NEW_YORK).plusDays(3).toString()));
		assertThat(future).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(future).bodyText().contains("id=\"status-panel\"").contains("Can&#39;t be in the future");

		MvcTestResult disallowed = htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "SAVED", "expectedStatus", "APPLIED"));
		assertThat(disallowed).hasStatus(HttpStatus.CONFLICT);
		assertThat(disallowed).bodyText().contains("Can&#39;t move from Applied to Saved");

		MvcTestResult unknown = htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "HIRED", "expectedStatus", "APPLIED"));
		assertThat(unknown).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(unknown).bodyText().contains("id=\"status-panel\"").doesNotContain("java.");

		assertThat(historyCount(id)).isOne();
	}

	@Test
	void undoButtonOnlyOnLatestEffectiveChange() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.SAVED);
		statuses.changeStatus(u.id(), id, ApplicationStatus.APPLIED, null, ApplicationStatus.SAVED);
		statuses.changeStatus(u.id(), id, ApplicationStatus.OA, null, ApplicationStatus.APPLIED);
		List<StatusChangeView> rows = statuses.history(u.id(), id);
		long created = rows.get(0).id();
		long applied = rows.get(1).id();
		long oa = rows.get(2).id();

		String body = body(get(u, "/applications/" + id));
		assertThat(occurrences(body, "/status/undo\"")).isEqualTo(2); // action + hx-post of one form
		assertThat(timelineRow(body, oa)).contains("/status/undo").contains("Applied → OA");
		assertThat(timelineRow(body, applied)).doesNotContain("/status/undo");
		assertThat(timelineRow(body, created)).doesNotContain("/status/undo");
		// Newest first.
		assertThat(body.indexOf("id=\"change-" + oa + "\"")).isLessThan(body.indexOf("id=\"change-" + applied + "\""));

		MvcTestResult undone = htmxPost(u, "/applications/" + id + "/status/undo", Map.of());
		assertThat(undone).hasStatusOk();
		String panel = body(undone);
		long undoRow = statuses.history(u.id(), id).get(3).id();
		assertThat(timelineRow(panel, oa)).contains("app-reverted").contains("undone").doesNotContain("/status/undo");
		assertThat(timelineRow(panel, undoRow)).contains("Undo").doesNotContain("/status/undo\"");
		assertThat(timelineRow(panel, applied)).contains("/status/undo");
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.APPLIED);

		statuses.undoLastChange(u.id(), id);
		String afterBoth = body(get(u, "/applications/" + id));
		// Only the creation row is effective now, and it can't be undone.
		assertThat(afterBoth).doesNotContain("/status/undo\"");
	}

	@Test
	void closingMovesAreQuieterAndCorrectionDefaultsToCurrentStatus() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		String body = body(get(u, "/applications/" + id));
		assertThat(body).contains("Move to:")
			.containsPattern("<button[^>]*name=\"status\"[^>]*class=\"outline\"[^>]*value=\"INTERVIEW\"")
			.containsPattern("<button[^>]*name=\"status\"[^>]*class=\"secondary outline\"[^>]*value=\"REJECTED\"")
			.containsPattern("<button[^>]*name=\"status\"[^>]*class=\"secondary outline\"[^>]*value=\"GHOSTED\"")
			.containsPattern("<button[^>]*name=\"status\"[^>]*class=\"secondary outline\"[^>]*value=\"WITHDRAWN\"")
			.containsPattern("<button[^>]*value=\"OA\"[^>]*title=\"Online assessment\"")
			.containsPattern("<option value=\"APPLIED\"\\s+selected=\"selected\">Applied \\(current\\)</option>")
			.containsPattern("<option value=\"SAVED\">Saved</option>")
			.containsPattern("<button[^>]*class=\"secondary outline app-auto\"[^>]*>Save correction</button>")
			// No panel Undo until a change is made from the panel.
			.doesNotContain("app-panel-message-row");
	}

	@Test
	void unchangedCorrectionShowsAFriendlyMessageAndRecordsNothing() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		long before = historyCount(id);

		MvcTestResult result = htmxPost(u, "/applications/" + id + "/status/correct",
				Map.of("status", "APPLIED", "statusDate", ""));
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(body(result)).contains("That&#39;s already the status. To fix only the date, pick the status it "
				+ "really was.")
			.doesNotContain("Can&#39;t move from")
			.doesNotContain("app-panel-message-row");
		assertThat(historyCount(id)).isEqualTo(before);
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.APPLIED);

		MvcTestResult plain = post(u, "/applications/" + id + "/status/correct", Map.of("status", "APPLIED"));
		assertThat(plain).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		assertThat(historyCount(id)).isEqualTo(before);
	}

	@Test
	void panelOffersUndoNextToTheConfirmationAfterAChange() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);

		String changed = body(htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "OA", "expectedStatus", "APPLIED", "statusDate", "")));
		Matcher row = Pattern.compile("<div class=\"app-panel-message-row\">.*?</div>", Pattern.DOTALL).matcher(changed);
		assertThat(row.find()).isTrue();
		assertThat(row.group()).contains("Status changed to OA")
			.contains("action=\"/applications/" + id + "/status/undo\"")
			.contains("hx-post=\"/applications/" + id + "/status/undo\"")
			.contains("hx-target=\"#status-panel\"")
			.contains("class=\"secondary outline app-panel-undo\"")
			.contains(">Undo</button>");
		// It reverts the same row the timeline offers (one undoable row, two forms).
		long oaRow = statuses.history(u.id(), id).get(1).id();
		assertThat(timelineRow(changed, oaRow)).contains("/status/undo");
		assertThat(occurrences(changed, "/status/undo\"")).isEqualTo(4);

		String corrected = body(htmxPost(u, "/applications/" + id + "/status/correct",
				Map.of("status", "INTERVIEW", "statusDate", "")));
		assertThat(corrected).contains("Status corrected to Interview").contains("app-panel-message-row")
			.contains(">Undo</button>");

		// After the undo itself, the confirmation has no Undo beside it.
		String undone = body(htmxPost(u, "/applications/" + id + "/status/undo", Map.of()));
		Matcher undoneRow = Pattern.compile("<div class=\"app-panel-message-row\">.*?</div>", Pattern.DOTALL)
			.matcher(undone);
		assertThat(undoneRow.find()).isTrue();
		assertThat(undoneRow.group()).contains("Change undone").doesNotContain("/status/undo");
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.OA);

		// A failed move shows no panel Undo.
		String failed = body(htmxPost(u, "/applications/" + id + "/status",
				Map.of("status", "OFFER", "expectedStatus", "SAVED", "statusDate", "")));
		assertThat(failed).doesNotContain("app-panel-message-row");
	}

	@Test
	void correctionIsRecordedWithoutExpectedStatus() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.REJECTED);

		MvcTestResult result = htmxPost(u, "/applications/" + id + "/status/correct",
				Map.of("status", "INTERVIEW", "statusDate", ""));
		assertThat(result).hasStatusOk();
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.INTERVIEW);
		long correction = statuses.history(u.id(), id).get(1).id();
		assertThat(timelineRow(body(result), correction)).contains("Corrected")
			.contains("Rejected → Interview")
			.contains("/status/undo");
	}

	@Test
	void automatedRowsAreTaggedBySource() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		statuses.applyAutomated(u.id(), id, ApplicationStatus.REJECTED, ChangedBy.EMAIL, null, null);

		String body = body(get(u, "/applications/" + id));
		long emailRow = statuses.history(u.id(), id).get(1).id();
		assertThat(timelineRow(body, emailRow)).contains("by email");
		assertThat(timelineRow(body, statuses.history(u.id(), id).get(0).id())).doesNotContain("by ");
	}

	@Test
	void detailPageListsLinkedEmailsAndLinksTimelineTag() {
		TestUser u = testUsers.create("UTC");
		long id = create(u, ApplicationStatus.APPLIED);
		// recordOutcome is package-private to ingest, so the pending row is inserted directly. It arrives after the
		// application was created, so accepting it may move the status.
		long emailId = jdbc.sql("""
				INSERT INTO inbound_emails (user_id, message_id, from_address, from_name, subject, received_at,
				  body_text, state, detected_status, confidence, application_id, note, fetched_at, processed_at)
				VALUES (:user, :msg, 'jobs@stripe.example', 'Stripe', '<b>Update</b> on your application',
				  clock_timestamp(), 'Sorry.', 'PENDING_REVIEW', 'REJECTED', 0.85, :app, 'Not sure',
				  clock_timestamp(), clock_timestamp())
				RETURNING id""")
			.param("user", u.id())
			.param("msg", "<" + UUID.randomUUID() + "@test.local>")
			.param("app", id)
			.query(Long.class)
			.single();
		inbox.accept(u.id(), emailId, new AcceptCommand(id, ApplicationStatus.REJECTED, null, null));

		String body = body(get(u, "/applications/" + id));
		long emailRow = statuses.history(u.id(), id).get(1).id();
		assertThat(timelineRow(body, emailRow))
			.containsPattern("<a class=\"app-tag\" href=\"/inbox/" + emailId + "\">by email</a>");
		assertThat(body).contains("id=\"emails-heading\"")
			.containsPattern("<a href=\"/inbox/" + emailId + "\">&lt;b&gt;Update&lt;/b&gt; on your application</a>")
			.contains(LocalDate.now(ZoneId.of("UTC")).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)))
			.contains("Accepted: Moved to Rejected")
			.doesNotContain("<b>Update</b>");

		// No linked email: the section says so, and a tag without an email is plain text.
		long other = create(u, ApplicationStatus.APPLIED);
		statuses.applyAutomated(u.id(), other, ApplicationStatus.REJECTED, ChangedBy.EMAIL, null, null);
		String otherBody = body(get(u, "/applications/" + other));
		assertThat(otherBody).contains("No emails linked yet.")
			.containsPattern("<span class=\"app-tag\">by email</span>");
	}

	@Test
	void otherUsersApplicationIs404Page() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long theirs = create(other, ApplicationStatus.APPLIED);

		assertThat(get(u, "/applications/" + theirs)).hasStatus(HttpStatus.NOT_FOUND).bodyText().contains("Not found");
		assertThat(htmxPost(u, "/applications/" + theirs + "/status",
				Map.of("status", "OA", "expectedStatus", "APPLIED"))).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(htmxPost(u, "/applications/" + theirs + "/status/undo", Map.of())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/applications/" + theirs + "/status/correct", Map.of("status", "OFFER")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(applications.get(other.id(), theirs).status()).isEqualTo(ApplicationStatus.APPLIED);
		assertThat(historyCount(theirs)).isOne();
	}

	@Test
	void statusPostWithoutCsrfIs403() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		MvcTestResult result = mvc.post().uri("/applications/" + id + "/status").with(PageAuth.as(u))
			.header("HX-Request", "true").param("status", "OA").param("expectedStatus", "APPLIED").exchange();
		assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(applications.get(u.id(), id).status()).isEqualTo(ApplicationStatus.APPLIED);
	}

	@Test
	void notesWithHtmlAreEscapedAndNewlinesKept() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.SAVED, null, null, null, null, "Line one\n<b>bold</b> & \"quoted\"");

		MvcTestResult page = get(u, "/applications/" + id);
		assertThat(page).bodyText()
			.containsPattern("<p class=\"app-pre-wrap\"[^>]*>Line one\n&lt;b&gt;bold&lt;/b&gt; &amp; &quot;quoted&quot;</p>")
			.contains("The &lt;i&gt;posting&lt;/i&gt;")
			.containsPattern("<details[^>]*>\\s*<summary>Job description</summary>")
			.doesNotContain("<b>bold</b>")
			.doesNotContain("<i>posting</i>");
	}

	@Test
	void salaryIsFormattedOnThePage() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.SAVED, 150_000, 180_000, "USD", SalaryPeriod.YEAR, null);
		assertThat(get(u, "/applications/" + id)).bodyText().contains("$150,000–$180,000 / year");

		long none = create(u, ApplicationStatus.SAVED);
		applications.update(u.id(), none, new UpdateApplicationCommand("Stripe", "Other", null, null, null, null,
				null, null, null, null, null, null));
		assertThat(get(u, "/applications/" + none)).bodyText().doesNotContain("Salary");
	}

	@Test
	void addAndDeleteInterviewInUserZone() {
		TestUser u = testUsers.create("America/New_York");
		long id = create(u, ApplicationStatus.INTERVIEW);
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = post(u, "/applications/" + id + "/interviews",
				Map.of("scheduledAt", "2026-12-03T14:30", "type", "TECHNICAL", "notes", "Bring <laptop>"), false,
				session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		var list = interviews.list(u.id(), id);
		assertThat(list).singleElement().satisfies(i -> {
			assertThat(i.scheduledAt()).isEqualTo(Instant.parse("2026-12-03T19:30:00Z"));
			assertThat(i.type()).isEqualTo(InterviewType.TECHNICAL);
		});

		MvcTestResult page = mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange();
		assertThat(page).bodyText()
			.contains("Interview added")
			.contains("Dec 3, 2026, 2:30 PM")
			.contains("Technical")
			.contains("Bring &lt;laptop&gt;");

		long interviewId = list.get(0).id();
		assertThat(post(u, "/interviews/" + interviewId + "/delete", Map.of("applicationId", String.valueOf(id))))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/applications/" + id);
		assertThat(interviews.list(u.id(), id)).isEmpty();
	}

	@Test
	void invalidInterviewTimeIsAFieldError() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.INTERVIEW);

		MvcTestResult blank = post(u, "/applications/" + id + "/interviews",
				Map.of("scheduledAt", "", "type", "PHONE_SCREEN", "notes", "keep me"));
		assertThat(blank).hasStatusOk();
		assertThat(blank).bodyText()
			.contains(ApplicationDetailController.INVALID_INTERVIEW_TIME)
			.contains("keep me")
			.containsPattern("<option value=\"PHONE_SCREEN\" selected=\"selected\">");

		assertThat(post(u, "/applications/" + id + "/interviews", Map.of("scheduledAt", "soon", "type", "OTHER")))
			.hasStatusOk()
			.bodyText()
			.contains(ApplicationDetailController.INVALID_INTERVIEW_TIME);
		assertThat(interviews.list(u.id(), id)).isEmpty();
	}

	@Test
	void addContactRedirectsBackToApplication() {
		TestUser u = testUsers.create();
		long id = create(u, ApplicationStatus.APPLIED);
		long companyId = applications.get(u.id(), id).companyId();
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = post(u, "/companies/" + companyId + "/contacts",
				Map.of("applicationId", String.valueOf(id), "name", "Ada <Lovelace>", "email", "ada@stripe.com",
						"role", "Recruiter", "linkedinUrl", ""),
				false, session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);
		assertThat(contacts.list(u.id(), companyId)).singleElement()
			.satisfies(c -> assertThat(c.name()).isEqualTo("Ada <Lovelace>"));

		MvcTestResult page = mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange();
		assertThat(page).bodyText().contains("Contact added").contains("Ada &lt;Lovelace&gt;").contains("Recruiter");

		MvcTestResult invalid = post(u, "/companies/" + companyId + "/contacts",
				Map.of("applicationId", String.valueOf(id), "name", "", "email", "not-an-email"));
		assertThat(invalid).hasStatusOk();
		assertThat(invalid).bodyText().contains("value=\"not-an-email\"").contains("app-field-error");
		assertThat(contacts.list(u.id(), companyId)).hasSize(1);

		long contactId = contacts.list(u.id(), companyId).get(0).id();
		assertThat(post(u, "/contacts/" + contactId + "/delete", Map.of("applicationId", String.valueOf(id))))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/applications/" + id);
		assertThat(contacts.list(u.id(), companyId)).isEmpty();

		assertThat(post(u, "/contacts/" + contactId + "/delete", Map.of("applicationId", "abc")))
			.hasStatus(HttpStatus.BAD_REQUEST)
			.bodyText()
			.contains("Bad request")
			.doesNotContain("java.");
	}

	@Test
	void cannotAddInterviewOrContactForAnotherUser() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long mine = create(u, ApplicationStatus.APPLIED);
		long theirs = create(other, ApplicationStatus.INTERVIEW);
		long theirCompany = applications.get(other.id(), theirs).companyId();
		long theirInterview = interviews
			.create(other.id(), theirs, new InterviewRequest(Instant.parse("2026-12-03T19:30:00Z"),
					InterviewType.ONSITE, null))
			.id();
		long theirContact = contacts.create(other.id(), theirCompany, new ContactRequest("Bob", null, null, null)).id();
		String mineId = String.valueOf(mine);

		assertThat(post(u, "/applications/" + theirs + "/interviews",
				Map.of("scheduledAt", "2026-12-03T14:30", "type", "TECHNICAL"))).hasStatus(HttpStatus.NOT_FOUND);
		// An invalid form is still a 404, not a re-rendered page.
		assertThat(post(u, "/applications/" + theirs + "/interviews", Map.of("scheduledAt", "", "type", "TECHNICAL")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/companies/" + theirCompany + "/contacts", Map.of("applicationId", mineId, "name", "Eve")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/companies/" + theirCompany + "/contacts", Map.of("applicationId", mineId, "name", "")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/interviews/" + theirInterview + "/delete", Map.of("applicationId", mineId)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/contacts/" + theirContact + "/delete", Map.of("applicationId", mineId)))
			.hasStatus(HttpStatus.NOT_FOUND);

		assertThat(count("SELECT count(*) FROM interviews WHERE application_id = :id", theirs)).isOne();
		assertThat(count("SELECT count(*) FROM contacts WHERE company_id = :id", theirCompany)).isOne();
		assertThat(count("SELECT count(*) FROM interviews WHERE application_id = :id", mine)).isZero();
	}

}

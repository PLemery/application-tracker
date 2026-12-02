package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.ApiExceptionHandler;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationFormPageTest {

	static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JobApplicationService applications;

	@Autowired
	CompanyService companies;

	@Autowired
	ResumeService resumes;

	@Autowired
	JdbcClient jdbc;

	private static Map<String, String> fields(String company, String title) {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("companyName", company);
		params.put("title", title);
		params.put("jobUrl", "");
		params.put("location", "");
		params.put("foundVia", "");
		params.put("resumeId", "");
		params.put("salaryMin", "");
		params.put("salaryMax", "");
		params.put("salaryCurrency", "");
		params.put("salaryPeriod", "");
		params.put("notes", "");
		params.put("descriptionSnapshot", "");
		return params;
	}

	private static Map<String, String> createFields(String company, String title) {
		Map<String, String> params = fields(company, title);
		params.put("initialStatus", "SAVED");
		params.put("statusDate", "");
		return params;
	}

	private MvcTestResult post(TestUser u, String uri, Map<String, String> params) {
		return post(u, uri, params, null);
	}

	private MvcTestResult post(TestUser u, String uri, Map<String, String> params, MockHttpSession session) {
		MockMvcRequestBuilder request = mvc.post().uri(uri).with(PageAuth.as(u)).with(csrf());
		params.forEach(request::param);
		if (session != null) {
			request = request.session(session);
		}
		return request.exchange();
	}

	private MvcTestResult get(TestUser u, String uri) {
		return mvc.get().uri(uri).with(PageAuth.as(u)).exchange();
	}

	private static long idFromRedirect(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.FOUND);
		String location = result.getResponse().getRedirectedUrl();
		assertThat(location).matches("/applications/\\d+");
		return Long.parseLong(location.substring("/applications/".length()));
	}

	private long countFor(TestUser u) {
		return jdbc.sql("SELECT count(*) FROM applications WHERE user_id = :u").param("u", u.id())
			.query(Long.class)
			.single();
	}

	private long createDirect(TestUser u, String company, String title, String jobUrl, ApplicationStatus status) {
		var cmd = new CreateApplicationCommand(company, title, jobUrl, null, null, null, null, null, null, null, null,
				null, status, null);
		return applications.create(u.id(), cmd).id();
	}

	@Test
	void newFormRendersChoicesAndDefaults() {
		TestUser u = testUsers.create("America/New_York");
		companies.findOrCreate(u.id(), "Stripe");
		long resume = resumes.create(u.id(), new ResumeRequest("Backend v2", null)).id();
		String today = LocalDate.now(NEW_YORK).toString();

		MvcTestResult page = get(u, "/applications/new");
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.containsPattern("<form[^>]*action=\"/applications\"[^>]*method=\"post\"")
			.contains("name=\"_csrf\"")
			.containsPattern("<input[^>]*list=\"company-options\"")
			.containsPattern("<datalist id=\"company-options\">\\s*<option value=\"Stripe\"")
			.containsPattern("<option value=\"" + resume + "\">Backend v2</option>")
			.containsPattern("<option value=\"SAVED\" selected=\"selected\">Saved</option>")
			.contains("<option value=\"WITHDRAWN\">Withdrawn</option>")
			.contains("Status date")
			.containsPattern("<input[^>]*type=\"date\"[^>]*name=\"statusDate\"[^>]*value=\"" + today + "\"")
			.contains("max=\"" + today + "\"")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");
	}

	@Test
	void createRedirectsToDetailWithFlash() {
		TestUser u = testUsers.create();
		MockHttpSession session = new MockHttpSession();
		Map<String, String> params = createFields("  Stripe  ", "Backend Engineer");
		params.put("jobUrl", "https://stripe.com/jobs/1");
		MvcTestResult result = post(u, "/applications", params, session);
		long id = idFromRedirect(result);

		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.companyName()).isEqualTo("Stripe");
		assertThat(details.status()).isEqualTo(ApplicationStatus.SAVED);
		assertThat(details.location()).isNull();
		assertThat(details.jobUrl()).isEqualTo("https://stripe.com/jobs/1");

		MvcTestResult detail = mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange();
		assertThat(detail).hasStatusOk()
			.bodyText()
			.contains("Application added")
			.contains("Stripe")
			.contains("Backend Engineer")
			.contains("class=\"app-badge status-saved\"")
			.contains("href=\"/applications/" + id + "/edit\"")
			.contains("hx-post=\"/applications/" + id + "/delete\"")
			.contains("hx-confirm=\"Delete this application and its history? This can't be undone.\"")
			.doesNotContain("style=\"");
	}

	@Test
	void createWithStatusDateTodayIsNotRejectedAsFuture() {
		TestUser u = testUsers.create("America/New_York");
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("initialStatus", "APPLIED");
		params.put("statusDate", LocalDate.now(NEW_YORK).toString());
		Instant before = Instant.now();
		long id = idFromRedirect(post(u, "/applications", params));

		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.status()).isEqualTo(ApplicationStatus.APPLIED);
		// Today means now, not noon (which could be later today).
		assertThat(details.appliedAt()).isBetween(before.minusSeconds(1), Instant.now());
	}

	@Test
	void pastStatusDateBecomesNoonLocal() {
		TestUser u = testUsers.create("America/New_York");
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("initialStatus", "APPLIED");
		params.put("statusDate", "2026-10-01");
		long id = idFromRedirect(post(u, "/applications", params));

		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.appliedAt()).isEqualTo(Instant.parse("2026-10-01T16:00:00Z"));
		assertThat(details.lastStatusChangeAt()).isEqualTo(Instant.parse("2026-10-01T16:00:00Z"));
	}

	@Test
	void futureStatusDateShowsFieldError() {
		TestUser u = testUsers.create("America/New_York");
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("initialStatus", "APPLIED");
		String future = LocalDate.now(NEW_YORK).plusDays(2).toString();
		params.put("statusDate", future);

		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains("Can&#39;t be in the future")
			.containsPattern("<input[^>]*name=\"statusDate\"[^>]*value=\"" + future + "\"")
			.containsPattern("<option value=\"APPLIED\" selected=\"selected\">Applied</option>")
			.contains("value=\"Backend Engineer\"");
		assertThat(countFor(u)).isZero();
	}

	@Test
	void unparseableStatusDateShowsFieldError() {
		TestUser u = testUsers.create();
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("statusDate", "last tuesday");
		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText().contains(StatusDates.INVALID_DATE);
		assertThat(countFor(u)).isZero();
	}

	@Test
	void validationErrorsReRenderWithInputEscaped() {
		TestUser u = testUsers.create();
		Map<String, String> params = createFields("<script>alert(1)</script>", "");
		params.put("jobUrl", "javascript:alert(1)");
		params.put("notes", "Pay \"100%\" <b>now</b>");
		params.put("salaryMin", "abc");

		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains("value=\"&lt;script&gt;alert(1)&lt;/script&gt;\"")
			.contains("Pay &quot;100%&quot; &lt;b&gt;now&lt;/b&gt;")
			.contains("Enter a link that starts with http:// or https://")
			.contains("Enter the job title")
			.contains("aria-invalid=\"true\"")
			.contains("Enter a whole number")
			.doesNotContain("must not be blank")
			.doesNotContain("must be an http")
			.doesNotContain("<script>alert(1)</script>")
			.doesNotContain("<b>now</b>")
			.doesNotContain("java.")
			.doesNotContain("Failed to convert");
		assertThat(countFor(u)).isZero();
	}

	@Test
	void serviceRuleViolationShowsFormError() {
		TestUser u = testUsers.create();
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("salaryMin", "200000");
		params.put("salaryMax", "100000");
		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains("Minimum salary cannot be greater than maximum salary")
			.contains("value=\"200000\"");
		assertThat(countFor(u)).isZero();
	}

	@Test
	void duplicateJobUrlShowsFieldErrorNot500() {
		TestUser u = testUsers.create();
		createDirect(u, "Stripe", "Backend Engineer", "https://stripe.com/jobs/1", ApplicationStatus.SAVED);

		Map<String, String> params = createFields("Stripe", "Platform Engineer");
		params.put("jobUrl", "https://stripe.com/jobs/1");
		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.containsPattern("<small[^>]*id=\"jobUrl-error\"[^>]*>" + JobApplicationService.DUPLICATE_JOB_URL)
			.containsPattern("<input[^>]*name=\"jobUrl\"[^>]*value=\"https://stripe.com/jobs/1\"")
			.contains("value=\"Platform Engineer\"");
		assertThat(countFor(u)).isOne();

		// Editing another application to the same URL is the same field error.
		long other = createDirect(u, "Plaid", "Engineer", null, ApplicationStatus.SAVED);
		Map<String, String> edit = fields("Plaid", "Engineer");
		edit.put("jobUrl", "https://stripe.com/jobs/1");
		MvcTestResult editResult = post(u, "/applications/" + other, edit);
		assertThat(editResult).hasStatusOk();
		assertThat(editResult).bodyText()
			.containsPattern("<small[^>]*id=\"jobUrl-error\"[^>]*>" + JobApplicationService.DUPLICATE_JOB_URL)
			.containsPattern("<form[^>]*action=\"/applications/" + other + "\"");
		assertThat(applications.get(u.id(), other).jobUrl()).isNull();
	}

	@Test
	void doubleSubmitOfSameJobUrlCreatesOneApplication() {
		TestUser u = testUsers.create();
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("jobUrl", "https://stripe.com/jobs/2");

		assertThat(post(u, "/applications", params)).hasStatus(HttpStatus.FOUND);
		MvcTestResult second = post(u, "/applications", params);
		assertThat(second).hasStatusOk().bodyText().contains(JobApplicationService.DUPLICATE_JOB_URL);
		assertThat(countFor(u)).isOne();
	}

	@Test
	void twoApplicationsWithEmptyJobUrlFieldAreAllowed() {
		TestUser u = testUsers.create();
		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("jobUrl", "   ");
		assertThat(post(u, "/applications", params)).hasStatus(HttpStatus.FOUND);
		params.put("jobUrl", "");
		assertThat(post(u, "/applications", params)).hasStatus(HttpStatus.FOUND);
		assertThat(countFor(u)).isEqualTo(2);
	}

	@Test
	void otherUsersResumeIdInFormIs404() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long theirs = resumes.create(other.id(), new ResumeRequest("Theirs", null)).id();

		Map<String, String> params = createFields("Stripe", "Backend Engineer");
		params.put("resumeId", String.valueOf(theirs));
		MvcTestResult result = post(u, "/applications", params);
		assertThat(result).hasStatus(HttpStatus.NOT_FOUND).bodyText().contains("Not found");
		assertThat(countFor(u)).isZero();

		long mine = createDirect(u, "Plaid", "Engineer", null, ApplicationStatus.SAVED);
		Map<String, String> edit = fields("Plaid", "Engineer");
		edit.put("resumeId", String.valueOf(theirs));
		assertThat(post(u, "/applications/" + mine, edit)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(applications.get(u.id(), mine).resumeId()).isNull();
	}

	@Test
	void editFormIsPrefilledWithoutStatusFields() {
		TestUser u = testUsers.create();
		long resume = resumes.create(u.id(), new ResumeRequest("Backend v2", null)).id();
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", "https://stripe.com/jobs/3", "Remote",
				FoundVia.REFERRAL, resume, 150000, 180000, "usd", SalaryPeriod.YEAR, "Some notes", null,
				ApplicationStatus.APPLIED, null);
		long id = applications.create(u.id(), cmd).id();

		MvcTestResult page = get(u, "/applications/" + id + "/edit");
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.containsPattern("<form[^>]*action=\"/applications/" + id + "\"[^>]*method=\"post\"")
			.contains("value=\"Stripe\"")
			.contains("value=\"Backend Engineer\"")
			.contains("value=\"https://stripe.com/jobs/3\"")
			.contains("value=\"Remote\"")
			.containsPattern("<option value=\"REFERRAL\" selected=\"selected\">Referral</option>")
			.containsPattern("<option value=\"" + resume + "\" selected=\"selected\">Backend v2</option>")
			.contains("value=\"150000\"")
			.contains("value=\"USD\"")
			.containsPattern("<option value=\"YEAR\" selected=\"selected\">")
			.contains("Some notes")
			.doesNotContain("name=\"initialStatus\"")
			.doesNotContain("name=\"statusDate\"")
			.doesNotContain("style=\"");
	}

	@Test
	void editDoesNotChangeStatus() {
		TestUser u = testUsers.create();
		long id = createDirect(u, "Stripe", "Backend Engineer", null, ApplicationStatus.APPLIED);
		Instant appliedAt = applications.get(u.id(), id).appliedAt();
		MockHttpSession session = new MockHttpSession();

		Map<String, String> params = fields("Stripe", "Staff Engineer");
		params.put("initialStatus", "OFFER");
		params.put("statusDate", "2026-01-01");
		params.put("status", "OFFER");
		MvcTestResult result = post(u, "/applications/" + id, params, session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + id);

		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.title()).isEqualTo("Staff Engineer");
		assertThat(details.status()).isEqualTo(ApplicationStatus.APPLIED);
		assertThat(details.appliedAt()).isEqualTo(appliedAt);
		assertThat(jdbc.sql("SELECT count(*) FROM status_history WHERE application_id = :id").param("id", id)
			.query(Long.class)
			.single()).isOne();

		assertThat(mvc.get().uri("/applications/" + id).with(PageAuth.as(u)).session(session).exchange())
			.bodyText()
			.contains("Application updated")
			.contains("Staff Engineer");
	}

	/**
	 * A concurrent edit, deterministically: renaming the company inserts a new company row inside
	 * the update's transaction; a trigger on that insert bumps the application's {@code version}
	 * first, so the application write loses the optimistic lock. The bump rolls back with it.
	 */
	@Test
	void concurrentEditIs409PageNot500() {
		TestUser u = testUsers.create();
		long id = createDirect(u, "Stripe", "Backend Engineer", null, ApplicationStatus.SAVED);
		String fn = "test_bump_version_edit_" + id;
		jdbc.sql("CREATE FUNCTION " + fn + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
				+ "UPDATE applications SET version = version + 1 WHERE id = " + id + "; RETURN NEW; END $$")
			.update();
		jdbc.sql("CREATE TRIGGER " + fn + " AFTER INSERT ON companies FOR EACH ROW WHEN (NEW.user_id = " + u.id()
				+ ") EXECUTE FUNCTION " + fn + "()").update();
		try {
			MvcTestResult result = post(u, "/applications/" + id, fields("Plaid", "Staff Engineer"));
			assertThat(result).hasStatus(HttpStatus.CONFLICT);
			assertThat(result).bodyText()
				.contains(ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL)
				.doesNotContain("Exception")
				.doesNotContain("java.");
		}
		finally {
			jdbc.sql("DROP TRIGGER " + fn + " ON companies").update();
			jdbc.sql("DROP FUNCTION " + fn + "()").update();
		}
		ApplicationDetails details = applications.get(u.id(), id);
		assertThat(details.title()).isEqualTo("Backend Engineer");
		assertThat(details.companyName()).isEqualTo("Stripe");
	}

	@Test
	void otherUsersApplicationPagesAre404() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long theirs = createDirect(other, "Plaid", "Engineer", null, ApplicationStatus.SAVED);

		assertThat(get(u, "/applications/" + theirs)).hasStatus(HttpStatus.NOT_FOUND).bodyText().contains("Not found");
		assertThat(get(u, "/applications/" + theirs + "/edit")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/applications/" + theirs, fields("Mine now", "Engineer")))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(post(u, "/applications/" + theirs + "/delete", Map.of())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(applications.get(other.id(), theirs).companyName()).isEqualTo("Plaid");
	}

	@Test
	void htmxDeleteReturnsHxRedirect() {
		TestUser u = testUsers.create();
		long id = createDirect(u, "Stripe", "Backend Engineer", null, ApplicationStatus.SAVED);
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = mvc.post().uri("/applications/" + id + "/delete").header("HX-Request", "true")
			.with(PageAuth.as(u)).with(csrf()).session(session).exchange();
		assertThat(result).hasStatusOk().hasHeader("HX-Redirect", "/applications");
		assertThat(countFor(u)).isZero();

		// htmx then does a fresh GET of /applications in the same session: the flash survives.
		MvcTestResult list = mvc.get().uri("/applications").with(PageAuth.as(u)).session(session).exchange();
		assertThat(list).hasStatusOk().bodyText().contains("Application deleted");
		// Shown once only.
		assertThat(mvc.get().uri("/applications").with(PageAuth.as(u)).session(session).exchange()).bodyText()
			.doesNotContain("Application deleted");
	}

	@Test
	void plainDeleteRedirectsWithFlash() {
		TestUser u = testUsers.create();
		long id = createDirect(u, "Stripe", "Backend Engineer", null, ApplicationStatus.SAVED);
		MockHttpSession session = new MockHttpSession();

		MvcTestResult result = post(u, "/applications/" + id + "/delete", Map.of(), session);
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications");
		assertThat(countFor(u)).isZero();
		assertThat(mvc.get().uri("/applications").with(PageAuth.as(u)).session(session).exchange()).bodyText()
			.contains("Application deleted");
	}

}

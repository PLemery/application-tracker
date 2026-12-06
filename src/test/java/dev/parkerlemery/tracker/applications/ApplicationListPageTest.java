package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import jakarta.servlet.RequestDispatcher;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationListPageTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	JobApplicationService applications;

	private long create(TestUser u, String company, String title, ApplicationStatus status) {
		return create(u, company, title, status, null);
	}

	private long create(TestUser u, String company, String title, ApplicationStatus status, Instant at) {
		var cmd = new CreateApplicationCommand(company, title, null, null, null, null, null, null, null, null, null,
				null, status, at);
		return applications.create(u.id(), cmd).id();
	}

	private MvcTestResult page(TestUser u, String uri, Object... vars) {
		return mvc.get().uri(uri, vars).with(PageAuth.as(u)).exchange();
	}

	private MvcTestResult htmx(TestUser u, String uri) {
		return mvc.get().uri(uri).header("HX-Request", "true").with(PageAuth.as(u)).exchange();
	}

	private static String vary(MvcTestResult result) {
		return String.join(",", result.getResponse().getHeaders("Vary"));
	}

	@Test
	void rendersOwnApplicationsOnly() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long stripe = create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		create(other, "Plaid", "Frontend Engineer", ApplicationStatus.OA);

		MvcTestResult result = page(u, "/applications");
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains("<html")
			.contains("action=\"/logout\"")
			.contains("id=\"results\"")
			.contains("Stripe")
			.contains("Backend Engineer")
			.contains("href=\"/applications/" + stripe + "\"")
			.contains("class=\"app-badge status-applied\"")
			.contains("href=\"/applications/new\"")
			.contains("Add application")
			.doesNotContain("Plaid")
			.doesNotContain("Frontend Engineer")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");
		assertThat(vary(result)).contains("HX-Request");
	}

	@Test
	void filterFormIsHtmxAndPlainGet() {
		TestUser u = testUsers.create();
		assertThat(page(u, "/applications")).bodyText()
			.containsPattern("<form[^>]*action=\"/applications\"[^>]*method=\"get\"")
			.containsPattern("<form[^>]*\\shx-get=\"/applications\"")
			.containsPattern("<form[^>]*\\shx-target=\"#results\"")
			.containsPattern("<form[^>]*\\shx-push-url=\"true\"")
			.contains("input changed delay:300ms")
			.contains("hx-trigger=\"change\"")
			.containsPattern("<button[^>]*type=\"submit\"")
			// The chips are the status filter: no separate status select, and no role="search" pill.
			.doesNotContain("<select name=\"status\"")
			.doesNotContain("role=\"search\"");
	}

	@Test
	void statusFilterAndSearchWork() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		create(u, "Plaid", "Frontend Engineer", ApplicationStatus.OA);
		create(u, "Ramp", "Designer", ApplicationStatus.SAVED);

		assertThat(page(u, "/applications?status=OA")).hasStatusOk()
			.bodyText()
			.contains("Plaid")
			.doesNotContain("Stripe")
			.doesNotContain("Ramp")
			.containsPattern("<a[^>]*class=\"app-chip status-oa\"[^>]*aria-current=\"true\"")
			// Searching from a status keeps it: the form carries the status as a hidden field.
			.contains("<input type=\"hidden\" name=\"status\" value=\"OA\">");

		assertThat(page(u, "/applications?q=strip")).hasStatusOk()
			.bodyText()
			.contains("Stripe")
			.doesNotContain("Plaid")
			.doesNotContain("Ramp")
			.contains("value=\"strip\"");

		assertThat(page(u, "/applications?status=APPLIED&status=OA&q=engineer&sort=COMPANY")).hasStatusOk()
			.bodyText()
			.contains("Stripe")
			.contains("Plaid")
			.doesNotContain("Ramp")
			.containsPattern("<option[^>]*value=\"COMPANY\"[^>]*selected");
	}

	@Test
	void statusChipsShowCountsAndKeepOtherFilters() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		create(u, "Plaid", "Frontend Engineer", ApplicationStatus.APPLIED);
		create(u, "Ramp", "Designer", ApplicationStatus.SAVED);

		assertThat(page(u, "/applications?q=eng&sort=COMPANY")).bodyText()
			.containsPattern("href=\"/applications\\?status=APPLIED&amp;q=eng&amp;sort=COMPANY\"[^>]*>\\s*Applied\\s*"
					+ "<span[^>]*>2</span>")
			.containsPattern("href=\"/applications\\?status=OFFER&amp;q=eng&amp;sort=COMPANY\"[^>]*>\\s*Offer\\s*"
					+ "<span[^>]*>0</span>")
			// Counts follow the search: "Designer" doesn't match "eng", so All is 2 and Saved 0.
			.containsPattern("href=\"/applications\\?status=SAVED&amp;q=eng&amp;sort=COMPANY\"[^>]*>\\s*Saved\\s*"
					+ "<span[^>]*>0</span>")
			.containsPattern("href=\"/applications\\?q=eng&amp;sort=COMPANY\"[^>]*>\\s*All\\s*<span[^>]*>2</span>");
		assertThat(page(u, "/applications")).bodyText()
			.containsPattern("href=\"/applications\\?status=SAVED&amp;sort=RECENT_ACTIVITY\"[^>]*>\\s*Saved\\s*"
					+ "<span[^>]*>1</span>")
			.containsPattern("href=\"/applications\\?sort=RECENT_ACTIVITY\"[^>]*>\\s*All\\s*<span[^>]*>3</span>");
	}

	@Test
	void paginationPreservesFiltersAndTargetsResults() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		create(u, "Plaid", "Frontend Engineer", ApplicationStatus.APPLIED);
		create(u, "Ramp", "Engineer", ApplicationStatus.APPLIED);
		create(u, "Brex", "Designer", ApplicationStatus.APPLIED);

		MvcTestResult first = page(u, "/applications?status=APPLIED&q=engineer&sort=COMPANY&size=2");
		assertThat(first).hasStatusOk()
			.bodyText()
			.contains("Plaid")
			.contains("Ramp")
			.doesNotContain("Stripe")
			.doesNotContain("Brex")
			.contains("Page 1 of 2")
			.contains("href=\"/applications?status=APPLIED&amp;q=engineer&amp;sort=COMPANY&amp;size=2&amp;page=1\"")
			.contains("hx-get=\"/applications?status=APPLIED&amp;q=engineer&amp;sort=COMPANY&amp;size=2&amp;page=1\"")
			.containsPattern("<nav[^>]*hx-target=\"#results\"");

		assertThat(page(u, "/applications?status=APPLIED&q=engineer&sort=COMPANY&size=2&page=1")).bodyText()
			.contains("Stripe")
			.doesNotContain("Plaid")
			.contains("Page 2 of 2")
			.contains("href=\"/applications?status=APPLIED&amp;q=engineer&amp;sort=COMPANY&amp;size=2\"");
	}

	@Test
	void searchTextIsEncodedInLinks() {
		TestUser u = testUsers.create();
		create(u, "C++ Shop", "Engineer", ApplicationStatus.APPLIED);
		assertThat(page(u, "/applications?q={q}", "C++ & more")).hasStatusOk()
			.bodyText()
			.contains("href=\"/applications?status=APPLIED&amp;q=C%2B%2B+%26+more&amp;sort=RECENT_ACTIVITY\"");
	}

	@Test
	void htmxRequestReturnsFragmentWithoutLayout() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);

		MvcTestResult fragment = htmx(u, "/applications?q=stripe");
		assertThat(fragment).hasStatusOk();
		assertThat(fragment).bodyText()
			.doesNotContain("<html")
			.doesNotContain("<form")
			.doesNotContain("action=\"/logout\"")
			.contains("id=\"results\"")
			.contains("Stripe");
		assertThat(vary(fragment)).contains("HX-Request");
	}

	@Test
	void htmxHistoryRestoreGetsTheFullPage() {
		TestUser u = testUsers.create();
		MvcTestResult restore = mvc.get().uri("/applications?q=x").header("HX-Request", "true")
			.header("HX-History-Restore-Request", "true").with(PageAuth.as(u)).exchange();
		assertThat(restore).hasStatusOk().bodyText().contains("<html").contains("id=\"results\"");
	}

	@Test
	void htmlInCompanyNameIsEscaped() {
		TestUser u = testUsers.create();
		create(u, "<script>alert(1)</script>", "Engineer <b>bold</b>", ApplicationStatus.SAVED);

		assertThat(page(u, "/applications")).hasStatusOk()
			.bodyText()
			.contains("&lt;script&gt;alert(1)&lt;/script&gt;")
			.contains("Engineer &lt;b&gt;bold&lt;/b&gt;")
			.doesNotContain("<script>alert(1)</script>")
			.doesNotContain("<b>bold</b>");
		assertThat(page(u, "/applications?q={q}", "<b>\"x\"")).hasStatusOk()
			.bodyText()
			.contains("value=\"&lt;b&gt;&quot;x&quot;\"");
	}

	@Test
	void emptyStateShown() {
		TestUser u = testUsers.create();
		assertThat(page(u, "/applications")).hasStatusOk()
			.bodyText()
			.contains("No applications yet")
			.contains("href=\"/applications/new\"")
			.doesNotContain("No applications match");

		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		assertThat(page(u, "/applications?status=OFFER")).hasStatusOk()
			.bodyText()
			.contains("No Offer applications.")
			.doesNotContain("No applications yet");
		// A search that matches nothing still knows the user has applications.
		assertThat(page(u, "/applications?status=REJECTED&q={q}", "Pinegrove <b>")).hasStatusOk()
			.bodyText()
			.contains("No Rejected applications match \u201cPinegrove &lt;b&gt;\u201d.")
			.doesNotContain("No applications yet");
		assertThat(page(u, "/applications?q=Pinegrove")).bodyText()
			.contains("No applications match \u201cPinegrove\u201d.");
	}

	@Test
	void datesUseTheUsersTimezone() {
		// 03:00 UTC on 10 Mar 2026 is still 9 Mar in New York.
		Instant at = Instant.parse("2026-03-10T03:00:00Z");
		TestUser newYork = testUsers.create("America/New_York");
		TestUser london = testUsers.create("Europe/London");
		create(newYork, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED, at);
		create(london, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED, at);

		assertThat(page(newYork, "/applications")).bodyText()
			.contains("Mar 9, 2026")
			.containsPattern("<time[^>]*title=\"Mar 9, 2026\"[^>]*>\\d+ days ago</time>");
		assertThat(page(london, "/applications")).bodyText().contains("Mar 10, 2026").doesNotContain("Mar 9, 2026");
	}

	@Test
	void recentActivityIsRelative() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.SAVED);
		assertThat(page(u, "/applications")).bodyText().containsPattern("<time[^>]*>today</time>");
	}

	@Test
	void unknownStatusIsBadRequest() {
		TestUser u = testUsers.create();
		for (String query : new String[] { "status=HIRED", "sort=NEWEST", "status=APPLIED&status=HIRED" }) {
			assertThat(page(u, "/applications?" + query)).hasStatus(HttpStatus.BAD_REQUEST)
				.bodyText()
				.contains("<html")
				.contains("Bad request")
				.doesNotContain("HIRED")
				.doesNotContain("NEWEST")
				.doesNotContain("java.")
				.doesNotContain("Failed to convert")
				.doesNotContain("Exception");
		}
	}

	@Test
	void notFoundRendersErrorPageWithoutStackTrace() {
		TestUser u = testUsers.create();
		MvcTestResult result = page(u, "/test-support/not-found");
		assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(result).bodyText()
			.contains("<html")
			.contains("Not found")
			.contains("href=\"/applications\"")
			.doesNotContain("NotFoundException")
			.doesNotContain("Application not found")
			.doesNotContain("at dev.parkerlemery")
			.doesNotContain("app-flash");
	}

	@Test
	void bootErrorControllerRendersTheSameErrorPage() {
		MvcTestResult notFound = mvc.get().uri("/error").accept(MediaType.TEXT_HTML)
			.requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404).exchange();
		assertThat(notFound).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(notFound).bodyText().contains("Not found").doesNotContain("app-flash");

		MvcTestResult failure = mvc.get().uri("/error").accept(MediaType.TEXT_HTML)
			.requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
			.requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("secret internals"))
			.exchange();
		assertThat(failure).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		assertThat(failure).bodyText()
			.contains("Something went wrong")
			.doesNotContain("secret internals")
			.doesNotContain("IllegalStateException")
			.doesNotContain("app-flash");
	}

}

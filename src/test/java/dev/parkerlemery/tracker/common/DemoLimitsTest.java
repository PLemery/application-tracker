package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationDetails;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.companies.CompanyService;
import dev.parkerlemery.tracker.companies.ContactRequest;
import dev.parkerlemery.tracker.companies.ContactService;
import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewService;
import dev.parkerlemery.tracker.interviews.InterviewType;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

/** Demo-only caps ({@link DemoLimits}): demo users hit them on the API and the pages; real users never do. */
@IntegrationTest
class DemoLimitsTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	JobApplicationService applications;

	@Autowired
	CompanyService companies;

	@Autowired
	ContactService contacts;

	@Autowired
	InterviewService interviews;

	@Autowired
	ResumeService resumes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Clock clock;

	private ApplicationDetails createApp(TestUser user, String company, String title) {
		return applications.create(user.id(), new CreateApplicationCommand(company, title, null, null, null, null,
				null, null, null, null, null, null, ApplicationStatus.APPLIED, null));
	}

	/** {@code count} applications, all at one company so the company cap isn't what stops them. */
	private void fillApplications(TestUser user, int count) {
		for (int i = 0; i < count; i++) {
			createApp(user, "Acme", "Engineer " + i);
		}
	}

	private MvcTestResult apiPost(TestUser user, String uri, String json) {
		return mvc.post().uri(uri).with(apiAuth.bearer(user)).contentType(MediaType.APPLICATION_JSON).content(json)
			.exchange();
	}

	private MvcTestResult pagePost(TestUser user, String uri, Map<String, String> params, MockHttpSession session) {
		var request = mvc.post().uri(uri).with(PageAuth.as(user)).with(csrf()).session(session);
		params.forEach(request::param);
		return request.exchange();
	}

	private MvcTestResult pageGet(TestUser user, String uri, MockHttpSession session) {
		return mvc.get().uri(uri).with(PageAuth.as(user)).session(session).exchange();
	}

	private static Map<String, String> applicationForm(String company, String title, String notes,
			String description) {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("companyName", company);
		params.put("title", title);
		params.put("notes", notes);
		params.put("descriptionSnapshot", description);
		params.put("initialStatus", "SAVED");
		return params;
	}

	private static String applicationJson(String title, String notes, String description) {
		return "{\"companyName\":\"Acme\",\"title\":\"" + title + "\",\"notes\":\"" + notes
				+ "\",\"descriptionSnapshot\":\"" + description + "\"}";
	}

	private long count(String sql, long userId) {
		return jdbc.sql(sql).param(userId).query(Long.class).single();
	}

	@Test
	void demoUserStopsAtOneHundredApplicationsOnApiAndPage() {
		TestUser demo = testUsers.createDemo();
		fillApplications(demo, DemoLimits.MAX_APPLICATIONS);

		MvcTestResult api = apiPost(demo, "/api/v1/applications", applicationJson("One more", "", ""));
		assertThat(api).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(api).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.LIMIT_REACHED);

		MvcTestResult page = pagePost(demo, "/applications", applicationForm("Acme", "One more", "", ""),
				new MockHttpSession());
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText().contains("app-flash-error").contains(DemoLimits.LIMIT_REACHED);

		assertThat(count("SELECT count(*) FROM applications WHERE user_id = ?", demo.id()))
			.isEqualTo(DemoLimits.MAX_APPLICATIONS);
	}

	@Test
	void realUserIsNotCappedAtOneHundredApplications() {
		TestUser real = testUsers.create();
		fillApplications(real, DemoLimits.MAX_APPLICATIONS);

		assertThat(apiPost(real, "/api/v1/applications", applicationJson("One more", "", "")))
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	void demoUserStopsAtFiftyContacts() {
		TestUser demo = testUsers.createDemo();
		ApplicationDetails app = createApp(demo, "Acme", "Engineer");
		for (int i = 0; i < DemoLimits.MAX_CONTACTS; i++) {
			contacts.create(demo.id(), app.companyId(), new ContactRequest("Person " + i, null, null, null));
		}

		MvcTestResult api = apiPost(demo, "/api/v1/companies/" + app.companyId() + "/contacts",
				"{\"name\":\"One more\"}");
		assertThat(api).hasStatus(HttpStatus.CONFLICT);
		assertThat(api).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.LIMIT_REACHED);

		MockHttpSession session = new MockHttpSession();
		MvcTestResult page = pagePost(demo, "/companies/" + app.companyId() + "/contacts",
				Map.of("applicationId", String.valueOf(app.id()), "name", "One more"), session);
		assertThat(page).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + app.id());
		assertThat(pageGet(demo, "/applications/" + app.id(), session)).bodyText()
			.contains("app-flash-error")
			.contains(DemoLimits.LIMIT_REACHED);
		assertThat(contacts.list(demo.id(), app.companyId())).hasSize(DemoLimits.MAX_CONTACTS);
	}

	@Test
	void demoUserStopsAtFiftyInterviews() {
		TestUser demo = testUsers.createDemo();
		ApplicationDetails app = createApp(demo, "Acme", "Engineer");
		InterviewRequest request = new InterviewRequest(clock.instant().plus(Duration.ofDays(1)),
				InterviewType.TECHNICAL, null);
		for (int i = 0; i < DemoLimits.MAX_INTERVIEWS; i++) {
			interviews.create(demo.id(), app.id(), request);
		}

		MvcTestResult api = apiPost(demo, "/api/v1/applications/" + app.id() + "/interviews",
				"{\"scheduledAt\":\"" + request.scheduledAt() + "\",\"type\":\"TECHNICAL\"}");
		assertThat(api).hasStatus(HttpStatus.CONFLICT);
		assertThat(api).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.LIMIT_REACHED);

		MockHttpSession session = new MockHttpSession();
		MvcTestResult page = pagePost(demo, "/applications/" + app.id() + "/interviews",
				Map.of("scheduledAt", "2030-01-02T10:00", "type", "TECHNICAL"), session);
		assertThat(page).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/applications/" + app.id());
		assertThat(pageGet(demo, "/applications/" + app.id(), session)).bodyText()
			.contains(DemoLimits.LIMIT_REACHED);
		assertThat(interviews.list(demo.id(), app.id())).hasSize(DemoLimits.MAX_INTERVIEWS);
	}

	@Test
	void demoUserStopsAtTenResumes() {
		TestUser demo = testUsers.createDemo();
		for (int i = 0; i < DemoLimits.MAX_RESUMES; i++) {
			resumes.create(demo.id(), new ResumeRequest("Resume " + i, null));
		}

		MvcTestResult api = apiPost(demo, "/api/v1/resumes", "{\"label\":\"One more\"}");
		assertThat(api).hasStatus(HttpStatus.CONFLICT);
		assertThat(api).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.LIMIT_REACHED);

		MockHttpSession session = new MockHttpSession();
		MvcTestResult page = pagePost(demo, "/resumes", Map.of("label", "One more", "fileUrl", ""), session);
		assertThat(page).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/resumes");
		assertThat(pageGet(demo, "/resumes", session)).bodyText()
			.contains("app-flash-error")
			.contains(DemoLimits.LIMIT_REACHED);
		assertThat(resumes.list(demo.id())).hasSize(DemoLimits.MAX_RESUMES);
	}

	@Test
	void demoUserStopsAtOneHundredCompaniesButCanReuseExistingOnes() {
		TestUser demo = testUsers.createDemo();
		for (int i = 0; i < DemoLimits.MAX_COMPANIES; i++) {
			companies.findOrCreate(demo.id(), "Company " + i);
		}

		assertThatThrownBy(() -> companies.findOrCreate(demo.id(), "One more")).isInstanceOf(ConflictException.class)
			.hasMessage(DemoLimits.LIMIT_REACHED);
		assertThat(companies.findOrCreate(demo.id(), " company 7 ").getName()).isEqualTo("Company 7");
	}

	@Test
	void demoUserTextIsCappedWithAFriendly400() {
		TestUser demo = testUsers.createDemo();
		String longNotes = "n".repeat(DemoLimits.MAX_NOTES_CHARS + 1);
		String longDescription = "d".repeat(DemoLimits.MAX_DESCRIPTION_CHARS + 1);

		MvcTestResult notes = apiPost(demo, "/api/v1/applications", applicationJson("Notes", longNotes, ""));
		assertThat(notes).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(notes).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.NOTES_TOO_LONG);
		MvcTestResult description = apiPost(demo, "/api/v1/applications",
				applicationJson("Description", "", longDescription));
		assertThat(description).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(description).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.DESCRIPTION_TOO_LONG);

		// Exactly at the caps is fine.
		assertThat(apiPost(demo, "/api/v1/applications", applicationJson("At the caps",
				"n".repeat(DemoLimits.MAX_NOTES_CHARS), "d".repeat(DemoLimits.MAX_DESCRIPTION_CHARS))))
			.hasStatus(HttpStatus.CREATED);

		MvcTestResult page = pagePost(demo, "/applications", applicationForm("Acme", "Page", "", longDescription),
				new MockHttpSession());
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText().contains("app-flash-error").contains(DemoLimits.DESCRIPTION_TOO_LONG);

		ApplicationDetails app = createApp(demo, "Acme", "Edit me");
		MvcTestResult edit = pagePost(demo, "/applications/" + app.id(),
				applicationForm("Acme", "Edit me", longNotes, ""), new MockHttpSession());
		assertThat(edit).hasStatusOk();
		assertThat(edit).bodyText().contains(DemoLimits.NOTES_TOO_LONG);

		MvcTestResult interviewApi = apiPost(demo, "/api/v1/applications/" + app.id() + "/interviews",
				"{\"scheduledAt\":\"2030-01-02T15:00:00Z\",\"type\":\"TECHNICAL\",\"notes\":\"" + longNotes + "\"}");
		assertThat(interviewApi).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(interviewApi).bodyJson().extractingPath("$.detail").isEqualTo(DemoLimits.NOTES_TOO_LONG);
		MvcTestResult interviewPage = pagePost(demo, "/applications/" + app.id() + "/interviews",
				Map.of("scheduledAt", "2030-01-02T10:00", "type", "TECHNICAL", "notes", longNotes),
				new MockHttpSession());
		assertThat(interviewPage).hasStatusOk();
		assertThat(interviewPage).bodyText().contains("app-field-error").contains(DemoLimits.NOTES_TOO_LONG);
		assertThat(interviews.list(demo.id(), app.id())).isEmpty();
	}

	@Test
	void realUserTextIsNotCappedByTheDemoLimits() {
		TestUser real = testUsers.create();
		String longNotes = "n".repeat(DemoLimits.MAX_NOTES_CHARS + 1);
		String longDescription = "d".repeat(DemoLimits.MAX_DESCRIPTION_CHARS + 1);

		assertThat(apiPost(real, "/api/v1/applications", applicationJson("Long", longNotes, longDescription)))
			.hasStatus(HttpStatus.CREATED);
		ApplicationDetails app = createApp(real, "Acme", "Interviews");
		assertThat(apiPost(real, "/api/v1/applications/" + app.id() + "/interviews",
				"{\"scheduledAt\":\"2030-01-02T15:00:00Z\",\"type\":\"TECHNICAL\",\"notes\":\"" + longNotes + "\"}"))
			.hasStatus(HttpStatus.CREATED);
		for (int i = 0; i < DemoLimits.MAX_RESUMES; i++) {
			resumes.create(real.id(), new ResumeRequest("Resume " + i, null));
		}
		assertThat(apiPost(real, "/api/v1/resumes", "{\"label\":\"One more\"}")).hasStatus(HttpStatus.CREATED);
	}

}

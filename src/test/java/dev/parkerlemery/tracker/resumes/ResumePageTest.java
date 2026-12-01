package dev.parkerlemery.tracker.resumes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.io.UnsupportedEncodingException;
import java.util.Map;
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
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.support.PageAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ResumePageTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ResumeService resumes;

	@Autowired
	JobApplicationService applications;

	@Autowired
	JdbcClient jdbc;

	private MvcTestResult get(TestUser u, MockHttpSession session) {
		return mvc.get().uri("/resumes").with(PageAuth.as(u)).session(session).exchange();
	}

	private MvcTestResult post(TestUser u, String uri, Map<String, String> params, boolean htmx,
			MockHttpSession session) {
		MockMvcRequestBuilder request = mvc.post().uri(uri).with(PageAuth.as(u)).with(csrf()).session(session);
		if (htmx) {
			request = request.header("HX-Request", "true");
		}
		params.forEach(request::param);
		return request.exchange();
	}

	private long applicationWith(TestUser u, long resumeId) {
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", null, null, null, resumeId, null, null,
				null, null, null, null, ApplicationStatus.APPLIED, null);
		return applications.create(u.id(), cmd).id();
	}

	private Long resumeIdOf(long appId) {
		return jdbc.sql("SELECT resume_id FROM applications WHERE id = :id").param("id", appId)
			.query(Long.class)
			.optional()
			.orElse(null);
	}

	private static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The whole {@code <input>} tag for a form field, whatever its attribute order. */
	private static String input(String body, String name) {
		Matcher m = Pattern.compile("<input[^>]*name=\"" + name + "\"[^>]*>").matcher(body);
		assertThat(m.find()).as("input %s", name).isTrue();
		return m.group();
	}

	@Test
	void resumesPageCrud() {
		TestUser u = testUsers.create();
		MockHttpSession session = new MockHttpSession();

		assertThat(get(u, session)).hasStatusOk()
			.bodyText()
			.contains("No resumes yet")
			.containsPattern("<form[^>]*action=\"/resumes\"[^>]*method=\"post\"")
			.contains("name=\"label\"")
			.contains("name=\"fileUrl\"");

		// Add: redirect back with a flash.
		MvcTestResult added = post(u, "/resumes",
				Map.of("label", "  Backend <v2>  ", "fileUrl", "https://drive.example.com/r"), false, session);
		assertThat(added).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/resumes");
		ResumeView resume = resumes.list(u.id()).getFirst();
		assertThat(resume.label()).isEqualTo("Backend <v2>");
		long app = applicationWith(u, resume.id());

		assertThat(get(u, session)).hasStatusOk()
			.bodyText()
			.contains("Resume added")
			.containsPattern("<td>Backend &lt;v2&gt;</td>")
			.containsPattern("<a href=\"https://drive.example.com/r\"[^>]*rel=\"noopener noreferrer\"")
			// Application count.
			.containsPattern("<td[^>]*>1</td>")
			.contains("hx-post=\"/resumes/" + resume.id() + "/delete\"")
			.contains("hx-confirm=\"Delete this resume? Applications that used it keep their data but lose the resume link.\"")
			.doesNotContain("No resumes yet")
			.doesNotContain("style=\"")
			.doesNotContain("<script>");

		// Another user cannot delete it.
		TestUser other = testUsers.create();
		assertThat(post(other, "/resumes/" + resume.id() + "/delete", Map.of(), true, new MockHttpSession()))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(get(other, new MockHttpSession())).bodyText().doesNotContain("Backend &lt;v2&gt;");

		// htmx delete: HX-Redirect, flash on the next GET, the application keeps its data.
		MvcTestResult deleted = post(u, "/resumes/" + resume.id() + "/delete", Map.of(), true, session);
		assertThat(deleted).hasStatusOk().hasHeader("HX-Redirect", "/resumes");
		assertThat(resumes.list(u.id())).isEmpty();
		assertThat(resumeIdOf(app)).isNull();
		assertThat(applications.get(u.id(), app).companyName()).isEqualTo("Stripe");
		assertThat(get(u, session)).bodyText().contains("Resume deleted").contains("No resumes yet");
		assertThat(get(u, session)).bodyText().doesNotContain("Resume deleted");

		// Plain delete (no JS): a 302 with the flash.
		long plain = resumes.create(u.id(), new ResumeRequest("General", null)).id();
		assertThat(post(u, "/resumes/" + plain + "/delete", Map.of(), false, session))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/resumes");
		assertThat(get(u, session)).bodyText().contains("Resume deleted");
		assertThat(resumes.list(u.id())).isEmpty();
	}

	@Test
	void duplicateResumeLabelShowsError() {
		TestUser u = testUsers.create();
		resumes.create(u.id(), new ResumeRequest("Backend", null));

		MvcTestResult result = post(u, "/resumes", Map.of("label", " backend ", "fileUrl", "https://x.example.com/cv"),
				false, new MockHttpSession());

		assertThat(result).hasStatusOk()
			.bodyText()
			.containsPattern("<small class=\"app-field-error\"[^>]*>A resume labeled backend already exists</small>");
		String body = body(result);
		assertThat(input(body, "label")).contains("value=\"backend\"").contains("aria-invalid=\"true\"");
		assertThat(input(body, "fileUrl")).contains("value=\"https://x.example.com/cv\"")
			.doesNotContain("aria-invalid");
		assertThat(resumes.list(u.id())).hasSize(1);
	}

	@Test
	void invalidResumeFieldsShowErrors() {
		TestUser u = testUsers.create();

		MvcTestResult result = post(u, "/resumes", Map.of("label", "  ", "fileUrl", "javascript:alert(1)"), false,
				new MockHttpSession());

		assertThat(result).hasStatusOk().bodyText().doesNotContain("href=\"javascript:");
		String body = body(result);
		assertThat(input(body, "label")).contains("aria-invalid=\"true\"");
		assertThat(input(body, "fileUrl")).contains("value=\"javascript:alert(1)\"").contains("aria-invalid=\"true\"");
		assertThat(resumes.list(u.id())).isEmpty();
	}

}

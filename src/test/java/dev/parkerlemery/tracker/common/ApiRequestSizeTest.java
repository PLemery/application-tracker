package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;

/** The API chain refuses bodies over 1 MB with a 413 ProblemDetail; the pages are unaffected. */
@IntegrationTest
class ApiRequestSizeTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	private static String applicationWithDescription(int chars) {
		return "{\"companyName\":\"Acme\",\"title\":\"Engineer\",\"descriptionSnapshot\":\"" + "x".repeat(chars) + "\"}";
	}

	@Test
	void bodyOverTheCapIs413ProblemDetail() {
		MvcTestResult result = mvc.post().uri("/api/v1/applications").with(apiAuth.bearer(testUsers.create()))
			.contentType(MediaType.APPLICATION_JSON)
			.content(applicationWithDescription(ApiRequestSizeFilter.MAX_BYTES))
			.exchange();

		assertThat(result).hasStatus(HttpStatus.CONTENT_TOO_LARGE).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(ApiRequestSizeFilter.DETAIL);
		assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(413);
	}

	@Test
	void oversizedLoginIsRefusedBeforeAuthentication() {
		MvcTestResult result = mvc.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\":\"a@b.c\",\"password\":\"" + "x".repeat(ApiRequestSizeFilter.MAX_BYTES) + "\"}")
			.exchange();

		assertThat(result).hasStatus(HttpStatus.CONTENT_TOO_LARGE);
	}

	@Test
	void maximumLengthDescriptionWrittenAsJsonEscapesFitsUnderTheCap() {
		// 100,000 characters (the field's limit) of non-ASCII text, each sent as a six-byte \\u escape:
		// about 600 KB, which a 256 KB cap used to refuse.
		String escaped = "\\u00e9".repeat(100_000);
		MvcTestResult result = mvc.post().uri("/api/v1/applications").with(apiAuth.bearer(testUsers.create()))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"companyName\":\"Acme\",\"title\":\"Engineer\",\"descriptionSnapshot\":\"" + escaped + "\"}")
			.exchange();

		assertThat(result).hasStatus(HttpStatus.CREATED);
	}

	@Test
	void bodyUnderTheCapIsHandledNormally() {
		MvcTestResult result = mvc.post().uri("/api/v1/applications").with(apiAuth.bearer(testUsers.create()))
			.contentType(MediaType.APPLICATION_JSON)
			.content(applicationWithDescription(90_000))
			.exchange();

		assertThat(result).hasStatus(HttpStatus.CREATED);
	}

}

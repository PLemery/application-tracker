package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
@RecordApplicationEvents
class AuthApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	private MvcTestResult postJson(String uri, String json) {
		return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
	}

	@Test
	void registerThenLoginReturnsUsableToken() throws Exception {
		String email = "api-" + UUID.randomUUID() + "@test.local";
		MvcTestResult registered = postJson("/api/v1/auth/register",
				"{\"email\":\"" + email + "\",\"password\":\"long-enough-pw\",\"timezone\":\"Europe/Berlin\"}");
		assertThat(registered).hasStatus(HttpStatus.CREATED);
		assertThat(registered).bodyJson().extractingPath("$.email").isEqualTo(email);
		assertThat(registered).bodyJson().extractingPath("$.id").isNotNull();
		Number id = JsonPath.read(registered.getResponse().getContentAsString(), "$.id");

		MvcTestResult login = postJson("/api/v1/auth/login",
				"{\"email\":\"" + email + "\",\"password\":\"long-enough-pw\"}");
		assertThat(login).hasStatusOk();
		assertThat(login).bodyJson().extractingPath("$.tokenType").isEqualTo("Bearer");
		assertThat(login).bodyJson().extractingPath("$.expiresIn").isEqualTo(7200);
		String token = JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken");
		assertThat(token).isNotBlank();

		MvcTestResult me = mvc.get().uri("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.exchange();
		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(id.intValue());
		assertThat(me).bodyJson().extractingPath("$.email").isEqualTo(email);
	}

	@Test
	void registerDuplicateEmailIs409ProblemDetail() {
		TestUsers.TestUser u = testUsers.create();
		MvcTestResult result = postJson("/api/v1/auth/register",
				"{\"email\":\"" + u.email() + "\",\"password\":\"long-enough-pw\"}");
		assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void registerWithShortPasswordIs400ProblemDetail() {
		MvcTestResult result = postJson("/api/v1/auth/register",
				"{\"email\":\"api-" + UUID.randomUUID() + "@test.local\",\"password\":\"short\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void loginWithWrongPasswordIs401ProblemDetail() {
		TestUsers.TestUser u = testUsers.create();
		MvcTestResult result = postJson("/api/v1/auth/login",
				"{\"email\":\"" + u.email() + "\",\"password\":\"wrong-password\"}");
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void loginPublishesAuthenticationEvents(ApplicationEvents events) {
		TestUsers.TestUser u = testUsers.create();
		postJson("/api/v1/auth/login", "{\"email\":\"" + u.email() + "\",\"password\":\"wrong-password\"}");
		postJson("/api/v1/auth/login", "{\"email\":\"" + u.email() + "\",\"password\":\"" + u.password() + "\"}");
		assertThat(events.stream(AuthenticationFailureBadCredentialsEvent.class)
			.filter(e -> u.email().equals(e.getAuthentication().getName()))).hasSize(1);
		assertThat(events.stream(AuthenticationSuccessEvent.class)
			.filter(e -> u.email().equals(e.getAuthentication().getName()))).hasSize(1);
	}

	@Test
	void loginWithUnknownEmailIs401ProblemDetail() {
		MvcTestResult result = postJson("/api/v1/auth/login",
				"{\"email\":\"nobody-" + UUID.randomUUID() + "@test.local\",\"password\":\"whatever-pw\"}");
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void loginWithBlankFieldsIs400WithFieldErrors() {
		MvcTestResult result = postJson("/api/v1/auth/login", "{\"email\":\"\",\"password\":\"\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
			.containsExactlyInAnyOrder("email", "password");
	}

	@Test
	void malformedJsonIs400ProblemDetail() {
		MvcTestResult result = postJson("/api/v1/auth/login", "{not json");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void apiAuthBearerAuthenticatesTestUser() {
		TestUsers.TestUser u = testUsers.create();
		MvcTestResult me = mvc.get().uri("/api/v1/auth/me").with(apiAuth.bearer(u)).exchange();
		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo((int) u.id());
		assertThat(me).bodyJson().extractingPath("$.email").isEqualTo(u.email());
	}

	@Test
	void protectedEndpointWithoutTokenIs401() {
		// The Bearer challenge proves the security chain (not the controller) rejected the request.
		MvcTestResult result = mvc.get().uri("/api/v1/auth/me").exchange();
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).startsWith("Bearer");
	}

	@Test
	void tamperedTokenIs401() throws Exception {
		TestUsers.TestUser u = testUsers.create();
		MvcTestResult login = postJson("/api/v1/auth/login",
				"{\"email\":\"" + u.email() + "\",\"password\":\"" + u.password() + "\"}");
		String token = JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken");
		// Flip a character in the middle of the signature (the last character may carry unused bits).
		int i = token.length() - 10;
		char flipped = token.charAt(i) == 'A' ? 'B' : 'A';
		String tampered = token.substring(0, i) + flipped + token.substring(i + 1);

		assertThat(mvc.get().uri("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
			.hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void swaggerUiAndApiDocsArePublic() throws Exception {
		MvcTestResult docs = mvc.get().uri("/v3/api-docs").exchange();
		assertThat(docs).hasStatusOk();
		assertThat(docs).bodyText().contains("bearerAuth").contains("Application Tracker API");
		Map<String, Object> schemes = JsonPath.read(docs.getResponse().getContentAsString(),
				"$.components.securitySchemes.bearerAuth");
		assertThat(schemes).containsEntry("type", "http").containsEntry("scheme", "bearer");

		assertThat(mvc.get().uri("/swagger-ui/index.html")).hasStatusOk();
	}

	@Nested
	@TestPropertySource(properties = "app.registration.enabled=false")
	class RegistrationDisabled {

		@Test
		void registrationDisabledReturns403() {
			MvcTestResult result = postJson("/api/v1/auth/register",
					"{\"email\":\"api-" + UUID.randomUUID() + "@test.local\",\"password\":\"long-enough-pw\"}");
			assertThat(result).hasStatus(HttpStatus.FORBIDDEN).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
			assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Registration is disabled");
		}

	}

}

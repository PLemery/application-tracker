package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.util.UUID;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
class WebAuthTest {

	static final String CSP = "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; "
			+ "object-src 'none'; frame-ancestors 'none'; form-action 'self'; base-uri 'self'";

	static final String LOCKED_MESSAGE = "Too many attempts. Try again in 15 minutes.";

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	private MvcTestResult formLogin(String email, String password, MockHttpSession session) {
		var request = mvc.post().uri("/login").param("email", email).param("password", password).with(csrf());
		if (session != null) {
			request = request.session(session);
		}
		return request.exchange();
	}

	private MvcTestResult apiLogin(String email, String password) {
		return apiLogin(email, password, "127.0.0.1");
	}

	private MvcTestResult apiLogin(String email, String password, String ip) {
		return mvc.post().uri("/api/v1/auth/login").with(fromIp(ip)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}").exchange();
	}

	private MvcTestResult formLoginFrom(String ip, String email, String password) {
		return mvc.post().uri("/login").with(fromIp(ip)).param("email", email).param("password", password)
			.with(csrf())
			.exchange();
	}

	/** The client address as the app sees it ({@code getRemoteAddr()}, proxy headers already applied in prod). */
	private static RequestPostProcessor fromIp(String ip) {
		return request -> {
			request.setRemoteAddr(ip);
			return request;
		};
	}

	private MvcTestResult loginErrorPage(MvcTestResult failedLogin) {
		return mvc.get().uri("/login?error").session(sessionOf(failedLogin)).exchange();
	}

	private static MockHttpSession sessionOf(MvcTestResult result) {
		return (MockHttpSession) result.getRequest().getSession(false);
	}

	private MockHttpSession loggedInSession(TestUsers.TestUser user) {
		MvcTestResult login = formLogin(user.email(), user.password(), null);
		assertThat(login).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");
		return sessionOf(login);
	}

	private static String redirectOf(MvcTestResult result) {
		return result.getResponse().getRedirectedUrl();
	}

	@Test
	void loginPageRendersWithWakeNotice() {
		MvcTestResult page = mvc.get().uri("/login").exchange();
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.contains("Free hosting: the first load can take up to a minute.")
			.contains("Track your job applications, their status history and how often employers reply.")
			.contains("name=\"email\"")
			.contains("name=\"password\"")
			.contains("name=\"_csrf\"")
			.contains("/vendor/pico-2.1.1.min.css")
			.contains("/vendor/htmx-2.0.11.min.js")
			.contains("/css/app.css")
			.contains("/js/app.js")
			.contains("name=\"htmx-config\"")
			.contains("includeIndicatorStyles")
			.contains("name=\"_csrf_header\"")
			.doesNotContain("<script>")
			.doesNotContain("style=\"");
	}

	@Test
	void staticAssetsArePublic() {
		assertThat(mvc.get().uri("/vendor/htmx-2.0.11.min.js")).hasStatusOk();
		assertThat(mvc.get().uri("/vendor/pico-2.1.1.min.css")).hasStatusOk();
		assertThat(mvc.get().uri("/vendor/chart-4.6.2.umd.min.js")).hasStatusOk();
		assertThat(mvc.get().uri("/css/app.css")).hasStatusOk();
		assertThat(mvc.get().uri("/js/app.js")).hasStatusOk();
	}

	@Test
	void appJsShowsAGenericErrorForFailedOrUnsentHtmxRequestsExceptUnauthorized() {
		assertThat(mvc.get().uri("/js/app.js")).bodyText()
			.contains("document.addEventListener(\"htmx:responseError\"")
			.contains("document.addEventListener(\"htmx:sendError\"")
			.contains("Something went wrong. Reload the page and try again.")
			.contains("xhr.status === 401")
			.contains("app-flash-error")
			.contains("role\", \"alert\"");
	}

	@Test
	void formLoginSuccessRedirectsToDashboard() {
		TestUsers.TestUser user = testUsers.create();
		assertThat(formLogin(user.email(), user.password(), null)).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
	}

	@Test
	void formLoginAfterADeepLinkReturnsToThatLink() {
		TestUsers.TestUser user = testUsers.create();
		MvcTestResult denied = mvc.get().uri("/resumes").exchange();
		assertThat(redirectOf(denied)).endsWith("/login");
		MvcTestResult login = formLogin(user.email(), user.password(), sessionOf(denied));
		assertThat(login).hasStatus(HttpStatus.FOUND);
		assertThat(redirectOf(login)).contains("/resumes").doesNotContain("/dashboard");
	}

	@Test
	void formLoginWithoutCsrfIsRejected() {
		TestUsers.TestUser user = testUsers.create();
		assertThat(mvc.post().uri("/login").param("email", user.email()).param("password", user.password()))
			.hasStatus(HttpStatus.FORBIDDEN);
	}

	@Test
	void wrongPasswordRedirectsToLoginErrorWithMessage() {
		TestUsers.TestUser user = testUsers.create();
		MvcTestResult login = formLogin(user.email(), "wrong-password", null);
		assertThat(login).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?error");
		MvcTestResult page = mvc.get().uri("/login?error").session(sessionOf(login)).exchange();
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText().contains("Invalid email or password.").doesNotContain(LOCKED_MESSAGE);
	}

	@Test
	void unauthenticatedPageRedirectsToLogin() {
		MvcTestResult result = mvc.get().uri("/applications").exchange();
		assertThat(result).hasStatus(HttpStatus.FOUND);
		assertThat(redirectOf(result)).endsWith("/login");
	}

	@Test
	void unauthenticatedHtmxRequestGets401WithHxRedirect() throws Exception {
		MvcTestResult result = mvc.get().uri("/applications").header("HX-Request", "true").exchange();
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).hasHeader("HX-Redirect", "/login");
		assertThat(result.getResponse().getContentAsString()).doesNotContain("<form");
	}

	@Test
	void expiredSessionHtmxPostGets401WithHxRedirect() throws Exception {
		// Session gone: the token app.js sends is stale, or none is sent at all.
		MvcTestResult stale = mvc.post().uri("/applications/1/status").header("HX-Request", "true")
			.header("X-CSRF-TOKEN", "stale-token").param("status", "APPLIED").exchange();
		assertThat(stale).hasStatus(HttpStatus.UNAUTHORIZED).hasHeader("HX-Redirect", "/login");
		assertThat(stale.getResponse().getContentAsString()).doesNotContain("<form");

		MvcTestResult absent = mvc.post().uri("/applications/1/status").header("HX-Request", "true").exchange();
		assertThat(absent).hasStatus(HttpStatus.UNAUTHORIZED).hasHeader("HX-Redirect", "/login");
	}

	@Test
	void badCsrfTokenStays403ForLoggedInHtmxAndForPlainRequests() {
		MockHttpSession session = loggedInSession(testUsers.create());
		MvcTestResult loggedIn = mvc.post().uri("/applications/1/status").session(session)
			.header("HX-Request", "true").header("X-CSRF-TOKEN", "bad-token").exchange();
		assertThat(loggedIn).hasStatus(HttpStatus.FORBIDDEN).doesNotContainHeader("HX-Redirect");

		MvcTestResult plain = mvc.post().uri("/applications/1/status").param("status", "APPLIED").exchange();
		assertThat(plain).hasStatus(HttpStatus.FORBIDDEN).doesNotContainHeader("HX-Redirect");
	}

	@Test
	void rootRedirectsToDashboardWhenLoggedIn() {
		MockHttpSession session = loggedInSession(testUsers.create());
		assertThat(mvc.get().uri("/").session(session)).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
	}

	@Test
	void logoutRedirectsToLoginWithMessage() {
		MockHttpSession session = loggedInSession(testUsers.create());
		MvcTestResult logout = mvc.post().uri("/logout").with(csrf()).session(session).exchange();
		assertThat(logout).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?logout");
		assertThat(mvc.get().uri("/login?logout")).bodyText().contains("You have been signed out.");
	}

	@Test
	void layoutNavShowsUserEmailLinksAndLogoutForm() {
		TestUsers.TestUser user = testUsers.create();
		MockHttpSession session = loggedInSession(user);
		MvcTestResult page = mvc.get().uri("/test-support/layout").session(session).exchange();
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.contains(user.email())
			.contains("href=\"/applications\"")
			.contains("href=\"/dashboard\"")
			.contains("href=\"/resumes\"")
			.contains("href=\"/swagger-ui.html\"")
			.contains("action=\"/logout\"")
			.contains("name=\"_csrf\"")
			.contains("Probe flash message")
			.contains("Probe flash error");
	}

	@Test
	void sixthAttemptIsLockedEvenWithCorrectPassword() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			assertThat(formLogin(user.email(), "wrong-password", null)).hasRedirectedUrl("/login?error");
		}
		MvcTestResult locked = formLogin(user.email(), user.password(), null);
		assertThat(locked).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?error");
		MvcTestResult page = mvc.get().uri("/login?error").session(sessionOf(locked)).exchange();
		assertThat(page).bodyText().contains(LOCKED_MESSAGE);
	}

	@Test
	void apiLoginIsLockedAfterFiveFailures() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			assertThat(apiLogin(user.email(), "wrong-password")).hasStatus(HttpStatus.UNAUTHORIZED);
		}
		MvcTestResult locked = apiLogin(user.email(), user.password());
		assertThat(locked).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(locked).bodyJson().extractingPath("$.detail").isEqualTo(LOCKED_MESSAGE);
	}

	@Test
	void lockFromOneIpDoesNotLockTheOwnerOnAnotherIp() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			assertThat(formLoginFrom("203.0.113.7", user.email(), "wrong-password")).hasRedirectedUrl("/login?error");
		}
		MvcTestResult locked = formLoginFrom("203.0.113.7", user.email(), user.password());
		assertThat(loginErrorPage(locked)).bodyText().contains(LOCKED_MESSAGE);
		assertThat(apiLogin(user.email(), user.password(), "203.0.113.7")).hasStatus(HttpStatus.TOO_MANY_REQUESTS);

		assertThat(formLoginFrom("198.51.100.8", user.email(), user.password())).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
		assertThat(apiLogin(user.email(), user.password(), "198.51.100.8")).hasStatusOk();
	}

	@Test
	void emailWideBackstopLocksAfterTwoHundredFailuresFromManyIps() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 200; i++) {
			// Four per address, under the per-IP limit.
			assertThat(apiLogin(user.email(), "wrong-password", "10.1.0." + (i / 4)))
				.hasStatus(HttpStatus.UNAUTHORIZED);
		}
		MvcTestResult locked = apiLogin(user.email(), user.password(), "192.0.2.99");
		assertThat(locked).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(locked).bodyJson().extractingPath("$.detail").isEqualTo(LOCKED_MESSAGE);
	}

	@Test
	void unknownEmailOverTheLimitLooksExactlyLikeAnExistingOne() throws Exception {
		TestUsers.TestUser user = testUsers.create();
		String unknown = "nobody-" + UUID.randomUUID() + "@test.local";
		for (int i = 0; i < 5; i++) {
			assertThat(formLogin(user.email(), "wrong-password", null)).hasRedirectedUrl("/login?error");
			assertThat(formLogin(unknown, "wrong-password", null)).hasRedirectedUrl("/login?error");
		}

		MvcTestResult knownForm = formLogin(user.email(), "wrong-password", null);
		MvcTestResult unknownForm = formLogin(unknown, "wrong-password", null);
		assertThat(unknownForm).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?error");
		assertThat(knownForm).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/login?error");
		assertThat(loginErrorPage(unknownForm)).bodyText().contains(LOCKED_MESSAGE);
		assertThat(loginErrorPage(knownForm)).bodyText().contains(LOCKED_MESSAGE);

		MvcTestResult knownApi = apiLogin(user.email(), "wrong-password");
		MvcTestResult unknownApi = apiLogin(unknown, "wrong-password");
		assertThat(unknownApi).hasStatus(HttpStatus.TOO_MANY_REQUESTS).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(unknownApi.getResponse().getContentAsString())
			.isEqualTo(knownApi.getResponse().getContentAsString())
			.contains(LOCKED_MESSAGE);
	}

	@Test
	void failuresOnFormAndApiCountTogether() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 3; i++) {
			formLogin(user.email(), "wrong-password", null);
		}
		apiLogin(user.email(), "wrong-password");
		apiLogin(user.email().toUpperCase(), "wrong-password");
		assertThat(apiLogin(user.email(), user.password())).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void successfulLoginResetsFailureCount() {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 4; i++) {
			apiLogin(user.email(), "wrong-password");
		}
		assertThat(apiLogin(user.email(), user.password())).hasStatusOk();
		for (int i = 0; i < 4; i++) {
			apiLogin(user.email(), "wrong-password");
		}
		assertThat(apiLogin(user.email(), user.password())).hasStatusOk();
	}

	@Test
	void hundredBytePasswordIs401OnApi() {
		TestUsers.TestUser user = testUsers.create();
		MvcTestResult result = apiLogin(user.email(), "x".repeat(100));
		assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		MvcTestResult unknown = apiLogin("nobody-" + UUID.randomUUID() + "@test.local", "x".repeat(100));
		assertThat(unknown).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void hundredBytePasswordIsLoginErrorOnForm() {
		TestUsers.TestUser user = testUsers.create();
		assertThat(formLogin(user.email(), "x".repeat(100), null)).hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/login?error");
		assertThat(formLogin("nobody-" + UUID.randomUUID() + "@test.local", "x".repeat(100), null))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/login?error");
	}

	@Test
	void cspHeaderOnPagesButNotOnSwagger() {
		MvcTestResult login = mvc.get().uri("/login").exchange();
		assertThat(login).hasHeader("Content-Security-Policy", CSP).hasHeader("Referrer-Policy", "same-origin");
		MvcTestResult swagger = mvc.get().uri("/swagger-ui/index.html").exchange();
		assertThat(swagger).hasStatusOk().doesNotContainHeader("Content-Security-Policy");
		assertThat(mvc.get().uri("/v3/api-docs")).doesNotContainHeader("Content-Security-Policy");
	}

	@Test
	void navMarksTheCurrentSectionAndMovesApiDocsToTheFooter() throws Exception {
		MockHttpSession session = loggedInSession(testUsers.create());
		String resumes = mvc.get().uri("/resumes").session(session).exchange().getResponse().getContentAsString();
		assertThat(resumes)
			.contains("<a href=\"/resumes\" aria-current=\"page\">Resumes</a>")
			.contains("<a href=\"/applications\">Applications</a>")
			.contains("<a href=\"/dashboard\">Dashboard</a>")
			// The brand link goes home (the dashboard) and is never marked current.
			.contains("<a href=\"/dashboard\"><strong>Application Tracker</strong></a>")
			.containsPattern("<footer[^>]*class=\"container app-footer\">\\s*<a href=\"/swagger-ui.html\">API docs</a>");
		assertThat(resumes.substring(resumes.indexOf("<nav"), resumes.indexOf("</nav>"))).doesNotContain("swagger");

		String newForm = mvc.get().uri("/applications/new").session(session).exchange().getResponse()
			.getContentAsString();
		assertThat(newForm).contains("<a href=\"/applications\" aria-current=\"page\">Applications</a>")
			.contains("<a href=\"/resumes\">Resumes</a>");
		assertThat(mvc.get().uri("/dashboard").session(session)).bodyText()
			.contains("<a href=\"/dashboard\" aria-current=\"page\">Dashboard</a>");
	}

	@Test
	void registerPageRendersTimezoneChoices() {
		MvcTestResult page = mvc.get().uri("/register").exchange();
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText()
			.contains("name=\"email\"")
			.contains("name=\"password\"")
			.contains("name=\"confirmPassword\"")
			.contains("name=\"timezone\"")
			.contains("name=\"otherTimezone\"")
			.contains("America/Chicago")
			.contains("America/Los_Angeles")
			.containsPattern("<option[^>]*value=\"America/New_York\"[^>]*selected");
	}

	@Test
	void registerPageCreatesUserAndLogsIn() {
		String email = "web-" + UUID.randomUUID() + "@test.local";
		MvcTestResult form = mvc.get().uri("/register").exchange();
		MockHttpSession session = sessionOf(form);
		String sessionIdBefore = session.getId();

		MvcTestResult result = mvc.post().uri("/register").session(session).with(csrf())
			.param("email", email).param("password", "long-enough-pw").param("confirmPassword", "long-enough-pw").param("timezone", "America/Chicago")
			.exchange();
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");

		MockHttpSession after = sessionOf(result);
		assertThat(after.getId()).isNotEqualTo(sessionIdBefore);
		SecurityContext saved = (SecurityContext) after
			.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
		assertThat(saved).isNotNull();
		assertThat(saved.getAuthentication().getName()).isEqualTo(email);

		// The follow-up request with only the session is authenticated: not redirected to /login.
		MvcTestResult followUp = mvc.get().uri("/").session(after).exchange();
		assertThat(followUp).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");
		assertThat(mvc.get().uri("/applications").session(after)).hasStatusOk();
		assertThat(mvc.get().uri("/test-support/layout").session(after)).hasStatusOk().bodyText().contains(email);
	}

	@Test
	void registerWithOtherTimezoneUsesTheTextField() {
		String email = "web-" + UUID.randomUUID() + "@test.local";
		MvcTestResult result = mvc.post().uri("/register").with(csrf())
			.param("email", email).param("password", "long-enough-pw").param("confirmPassword", "long-enough-pw").param("timezone", "OTHER")
			.param("otherTimezone", "Europe/Berlin")
			.exchange();
		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");
	}

	@Test
	void registerWithShortPasswordShowsErrorAndKeepsEmail() {
		String email = "web-" + UUID.randomUUID() + "@test.local";
		MvcTestResult result = mvc.post().uri("/register").with(csrf())
			.param("email", email).param("password", "short").param("confirmPassword", "short").param("timezone", "America/Denver")
			.exchange();
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains("Password must be at least 10 characters")
			.contains("value=\"" + email + "\"")
			.containsPattern("<option[^>]*value=\"America/Denver\"[^>]*selected")
			.doesNotContain("value=\"short\"");
	}

	@Test
	void registerWithMismatchedConfirmationShowsErrorAndCreatesNoUser() {
		String email = "web-" + UUID.randomUUID() + "@test.local";
		MvcTestResult result = mvc.post().uri("/register").with(csrf())
			.param("email", email).param("password", "long-enough-pw").param("confirmPassword", "long-enough-pX")
			.param("timezone", "America/Denver")
			.exchange();
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText()
			.contains(AuthPageController.PASSWORD_MISMATCH_MESSAGE)
			.contains("value=\"" + email + "\"")
			.containsPattern("<option[^>]*value=\"America/Denver\"[^>]*selected")
			.doesNotContain("value=\"long-enough-pw\"")
			.doesNotContain("value=\"long-enough-pX\"");

		// No account was created: the same email still registers.
		assertThat(mvc.post().uri("/register").with(csrf())
			.param("email", email).param("password", "long-enough-pw").param("confirmPassword", "long-enough-pw")
			.param("timezone", "America/Denver")).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");
	}

	@Test
	void registerWithExistingEmailShowsError() {
		TestUsers.TestUser user = testUsers.create();
		MvcTestResult result = mvc.post().uri("/register").with(csrf())
			.param("email", user.email()).param("password", "long-enough-pw").param("confirmPassword", "long-enough-pw").param("timezone", "America/New_York")
			.exchange();
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText().contains("An account with this email already exists");
	}

	@Test
	void registerEscapesUserInput() {
		MvcTestResult result = mvc.post().uri("/register").with(csrf())
			.param("email", "<script>alert(1)</script>").param("password", "short").param("timezone", "OTHER")
			.param("otherTimezone", "<b>x</b>")
			.exchange();
		assertThat(result).hasStatusOk();
		assertThat(result).bodyText().doesNotContain("<script>alert(1)</script>").doesNotContain("<b>x</b>");
	}

	@Test
	void registerWithoutCsrfIsRejected() {
		assertThat(mvc.post().uri("/register").param("email", "web-" + UUID.randomUUID() + "@test.local")
			.param("password", "long-enough-pw")).hasStatus(HttpStatus.FORBIDDEN);
	}

	@Nested
	@TestPropertySource(properties = "app.registration.enabled=false")
	class RegistrationDisabled {

		@Test
		void registerReturns404WhenDisabled() {
			assertThat(mvc.get().uri("/register")).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(mvc.post().uri("/register").with(csrf())
				.param("email", "web-" + UUID.randomUUID() + "@test.local")
				.param("password", "long-enough-pw")
				.param("timezone", "America/New_York")).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(mvc.get().uri("/login")).bodyText().doesNotContain("href=\"/register\"");
		}

	}

}

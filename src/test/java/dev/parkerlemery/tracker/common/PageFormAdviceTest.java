package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import dev.parkerlemery.tracker.IntegrationTest;

@IntegrationTest
class PageFormAdviceTest {

	@Autowired
	MockMvcTester mvc;

	/**
	 * Form login (Spring Security's filter) never trims, so registration must not trim either, or
	 * a password with surrounding spaces could never sign in.
	 */
	@Test
	void passwordWithSurroundingSpacesRegistersUntrimmedAndCanLogIn() {
		String email = "spaced-" + UUID.randomUUID() + "@test.local";
		String password = "  spaced pass 123  ";
		assertThat(mvc.post().uri("/register").with(csrf()).param("email", email).param("password", password)
			.param("confirmPassword", password).param("timezone", "America/New_York")).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/dashboard");

		assertThat(mvc.post().uri("/login").with(csrf()).param("email", email).param("password", password))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/dashboard");
		assertThat(mvc.post().uri("/login").with(csrf()).param("email", email).param("password", password.strip()))
			.hasStatus(HttpStatus.FOUND)
			.hasRedirectedUrl("/login?error");
	}

}

package dev.parkerlemery.tracker.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import dev.parkerlemery.tracker.IntegrationTest;

/**
 * The outer class runs in the shared default context (demo off); the nested class shares the
 * {@link DemoEnabled} context with {@link DemoDataServiceTest}.
 */
@IntegrationTest
class DemoLoginTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	JdbcClient jdbc;

	@Test
	void loginPageShowsDemoCredentialsOnlyWhenEnabled() {
		MvcTestResult page = mvc.get().uri("/login").exchange();
		assertThat(page).hasStatusOk();
		assertThat(page).bodyText().doesNotContain("Try the demo").doesNotContain(DemoEnabled.EMAIL);
	}

	@Test
	void demoResetJobIsANoOpWhenDisabled() {
		MvcTestResult result = mvc.post().uri("/internal/jobs/demo-reset")
			.header("X-Job-Token", DemoDataServiceTest.JOB_TOKEN)
			.exchange();

		assertThat(result).hasStatusOk();
		assertThat(result).bodyJson().extractingPath("$.itemsProcessed").isEqualTo(0);
		assertThat(jdbc.sql("SELECT count(*) FROM users WHERE lower(email) = ?").param(DemoEnabled.EMAIL)
			.query(Long.class)
			.single()).isZero();
	}

	@Nested
	@DemoEnabled
	class Enabled {

		@Test
		void loginPageShowsDemoCredentialsOnlyWhenEnabled() {
			MvcTestResult page = mvc.get().uri("/login").exchange();
			assertThat(page).hasStatusOk();
			assertThat(page).bodyText()
				.contains("Try the demo")
				.contains(DemoEnabled.EMAIL)
				.contains(DemoEnabled.PASSWORD)
				.doesNotContain("style=\"");
		}

		@Test
		void tryTheDemoButtonPostsTheDemoCredentials() {
			MvcTestResult page = mvc.get().uri("/login").exchange();
			assertThat(page).bodyText()
				.contains("<input type=\"hidden\" name=\"email\" value=\"" + DemoEnabled.EMAIL + "\">")
				.contains("<input type=\"hidden\" name=\"password\" value=\"" + DemoEnabled.PASSWORD + "\">");
		}

	}

}

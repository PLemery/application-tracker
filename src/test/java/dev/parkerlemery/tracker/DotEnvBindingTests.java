package dev.parkerlemery.tracker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * A .env file is imported as a plain properties file, so its UPPER_SNAKE names only reach
 * the app.* keys through the ${...} placeholders in application.yml. Uses an empty
 * configuration (no auto-configuration, no database) so it stays cheap.
 */
@SpringBootTest(classes = DotEnvBindingTests.EmptyConfig.class, properties = {
		"APP_JOBS_TOKEN=from-dotenv-style",
		"APP_JWT_SECRET=dotenv-secret",
		"APP_REGISTRATION_ENABLED=false",
		"APP_DEMO_ENABLED=true",
		"APP_DEMO_PASSWORD=dotenv-demo-password" })
class DotEnvBindingTests {

	@Configuration(proxyBeanMethods = false)
	static class EmptyConfig {
	}

	@Autowired
	Environment environment;

	@Test
	void upperSnakeNamesFromDotEnvBindToAppProperties() {
		assertThat(environment.getProperty("app.jobs.token")).isEqualTo("from-dotenv-style");
		assertThat(environment.getProperty("app.jwt.secret")).isEqualTo("dotenv-secret");
		assertThat(environment.getProperty("app.registration.enabled")).isEqualTo("false");
		assertThat(environment.getProperty("app.demo.enabled")).isEqualTo("true");
		assertThat(environment.getProperty("app.demo.password")).isEqualTo("dotenv-demo-password");
	}

}

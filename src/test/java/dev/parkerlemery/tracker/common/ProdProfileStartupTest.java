package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The real {@code application.yml} + {@code application-prod.yml} under the {@code prod} profile:
 * secrets have no defaults, so a missing or blank one stops startup. (Binding alone would not:
 * it keeps an unresolvable placeholder as literal text, so {@link ProductionChecks} does it.) Uses only
 * {@link AppProperties} and {@link ProductionChecks} (no database), so it stays cheap.
 */
class ProdProfileStartupTest {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(AppProperties.class)
	@Import(ProductionChecks.class)
	static class Config {
	}

	private static final String JWT_SECRET = "APP_JWT_SECRET=A7SGk4w2xZ9W1iwwfDdkH+E+UCcaMaDyyl5CC5ImPzNG6yer59EDxJCsTM6u832q";

	private static final String JOBS_TOKEN = "APP_JOBS_TOKEN=prod-test-token";

	/** Values go in as command-line arguments, which take precedence like real environment variables. */
	private static ConfigurableApplicationContext startProd(String... values) {
		return new SpringApplicationBuilder(Config.class).web(WebApplicationType.NONE)
			.profiles("prod")
			.properties("spring.main.banner-mode=off", "logging.level.root=OFF")
			.run(Arrays.stream(values).map(value -> "--" + value).toArray(String[]::new));
	}

	@Test
	void startsWithBothSecretsAndAppliesProdDefaults() {
		try (ConfigurableApplicationContext ctx = startProd(JWT_SECRET, JOBS_TOKEN)) {
			AppProperties p = ctx.getBean(AppProperties.class);
			assertThat(p.jobs().token()).isEqualTo("prod-test-token");
			assertThat(p.registration().enabled()).isFalse();
			assertThat(p.demo().enabled()).isTrue();
			assertThat(p.demo().password()).isEqualTo("demo-tracker-2026");
			assertThat(ctx.getEnvironment().getProperty("spring.datasource.hikari.maximum-pool-size")).isEqualTo("4");
			assertThat(ctx.getEnvironment().getProperty("server.servlet.session.cookie.secure")).isEqualTo("true");
			assertThat(ctx.getEnvironment().getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
			// Tomcat's RemoteIpValve, not Spring's filter (which trusts the left-most, client-supplied XFF value).
			assertThat(ctx.getEnvironment().getProperty("server.request.header.forwarded.strategy"))
				.isEqualTo("web-server");
			assertThat(ctx.getEnvironment().getProperty("server.forward-headers-strategy")).isNull();
			// Behind Render's Cloudflare edge the client is CF-Connecting-IP; XFF's right-most hop is Cloudflare.
			assertThat(ctx.getEnvironment().getProperty("server.tomcat.remoteip.remote-ip-header"))
				.isEqualTo("CF-Connecting-IP");
			assertThat(ctx.getEnvironment().getProperty("spring.docker.compose.enabled")).isEqualTo("false");
		}
	}

	@Test
	void missingJwtSecretFailsStartup() {
		assertThatThrownBy(() -> startProd(JOBS_TOKEN).close()).isInstanceOf(IllegalStateException.class)
			.hasMessage("app.jwt.secret must be set in production (set APP_JWT_SECRET)")
			.rootCause()
			.hasMessageContaining("Could not resolve placeholder 'APP_JWT_SECRET'");
	}

	@Test
	void missingJobsTokenFailsStartup() {
		assertThatThrownBy(() -> startProd(JWT_SECRET).close()).isInstanceOf(IllegalStateException.class)
			.hasMessage("app.jobs.token must be set in production (set APP_JOBS_TOKEN)")
			.rootCause()
			.hasMessageContaining("Could not resolve placeholder 'APP_JOBS_TOKEN'");
	}

	@Test
	void blankJwtSecretFailsStartup() {
		assertThatThrownBy(() -> startProd("APP_JWT_SECRET=  ", JOBS_TOKEN).close())
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("app.jwt.secret must be set in production (set APP_JWT_SECRET)");
	}

	@Test
	void blankJobsTokenFailsStartup() {
		assertThatThrownBy(() -> startProd(JWT_SECRET, "APP_JOBS_TOKEN=  ").close())
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("app.jobs.token must be set in production (set APP_JOBS_TOKEN)");
	}

	@Test
	void prodWithMailEnabledAndNoPasswordFailsStartup() {
		assertThatThrownBy(() -> startProd(JWT_SECRET, JOBS_TOKEN, "APP_MAIL_ENABLED=true",
				"APP_MAIL_USERNAME=me@gmail.com", "APP_OWNER_EMAIL=me@gmail.com")
			.close()).isInstanceOf(IllegalStateException.class)
			.hasMessage("app.mail.password must be set in production (set APP_MAIL_PASSWORD)");
	}

	@Test
	void prodMailIsOffByDefault() {
		try (ConfigurableApplicationContext ctx = startProd(JWT_SECRET, JOBS_TOKEN)) {
			AppProperties.Mail mail = ctx.getBean(AppProperties.class).mail();
			assertThat(mail.enabled()).isFalse();
			assertThat(mail.host()).isEqualTo("imap.gmail.com");
			assertThat(mail.folder()).isEqualTo("job-apps");
		}
	}

}

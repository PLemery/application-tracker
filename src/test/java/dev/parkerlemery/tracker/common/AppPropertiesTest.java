package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Binding and startup checks for {@link AppProperties}, without a database. */
class AppPropertiesTest {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(AppProperties.class)
	static class Config {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(Config.class)
		.withPropertyValues("app.default-timezone=America/New_York", "app.registration.enabled=true",
				"app.jwt.secret=secret", "app.jwt.ttl=PT2H", "app.jobs.token=jobs",
				"app.demo.email=demo@example.com");

	@Test
	void bindsAllKeys() {
		runner.withPropertyValues("app.demo.enabled=true", "app.demo.password=demo-password").run(ctx -> {
			AppProperties p = ctx.getBean(AppProperties.class);
			assertThat(p.defaultTimezone()).isEqualTo("America/New_York");
			assertThat(p.registration().enabled()).isTrue();
			assertThat(p.jwt().secret()).isEqualTo("secret");
			assertThat(p.jwt().ttl()).isEqualTo(Duration.ofHours(2));
			assertThat(p.jobs().token()).isEqualTo("jobs");
			assertThat(p.demo().enabled()).isTrue();
			assertThat(p.demo().email()).isEqualTo("demo@example.com");
			assertThat(p.demo().password()).isEqualTo("demo-password");
		});
	}

	@Test
	void blankDemoPasswordFailsStartupWhenDemoEnabled() {
		runner.withPropertyValues("app.demo.enabled=true", "app.demo.password=  ").run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.demo.password must be set when app.demo.enabled=true");
		});
	}

	@Test
	void demoPasswordTooShortForAccountsFailsStartupWhenDemoEnabled() {
		runner.withPropertyValues("app.demo.enabled=true", "app.demo.password=short-pw").run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.demo.password is not a valid account password")
				.hasMessageContaining("Password must be at least 10 characters");
		});
	}

	@Test
	void demoPasswordOverBcryptLimitFailsStartupWhenDemoEnabled() {
		// 37 characters but 74 UTF-8 bytes: over BCrypt's 72-byte limit.
		runner.withPropertyValues("app.demo.enabled=true", "app.demo.password=" + "é".repeat(37)).run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.demo.password is not a valid account password")
				.hasMessageContaining("Password must be at most 72 bytes");
		});
	}

	@Test
	void blankDemoEmailFailsStartupWhenDemoEnabled() {
		runner.withPropertyValues("app.demo.enabled=true", "app.demo.password=demo-password", "app.demo.email= ")
			.run(ctx -> {
				assertThat(ctx).hasFailed();
				assertThat(ctx.getStartupFailure()).rootCause()
					.hasMessageContaining("app.demo.email must be set when app.demo.enabled=true");
			});
	}

	@Test
	void shortDemoPasswordIsFineWhenDemoDisabled() {
		runner.withPropertyValues("app.demo.enabled=false", "app.demo.password=short").run(ctx -> {
			assertThat(ctx).hasNotFailed();
		});
	}

	@Test
	void blankDemoPasswordIsFineWhenDemoDisabled() {
		runner.withPropertyValues("app.demo.enabled=false", "app.demo.password=").run(ctx -> {
			assertThat(ctx).hasNotFailed();
			assertThat(ctx.getBean(AppProperties.class).demo().enabled()).isFalse();
		});
	}

	private static final String[] MAIL_ON = { "app.mail.enabled=true", "app.mail.host=imap.gmail.com",
			"app.mail.port=993", "app.mail.ssl=true", "app.mail.username=me@gmail.com",
			"app.mail.password=app-password", "app.mail.folder=job-apps", "app.mail.since=2026-06-01",
			"app.mail.fetch-batch=50", "app.mail.process-batch=100", "app.owner-email=me@gmail.com" };

	@Test
	void bindsMailKeys() {
		runner.withPropertyValues(MAIL_ON).run(ctx -> {
			AppProperties p = ctx.getBean(AppProperties.class);
			assertThat(p.ownerEmail()).isEqualTo("me@gmail.com");
			assertThat(p.mail()).isEqualTo(new AppProperties.Mail(true, "imap.gmail.com", 993, true, "me@gmail.com",
					"app-password", "job-apps", LocalDate.of(2026, 6, 1), 50, 100));
		});
	}

	@Test
	void mailEnabledWithoutPasswordFails() {
		runner.withPropertyValues(MAIL_ON).withPropertyValues("app.mail.password= ").run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.mail.password must be set when app.mail.enabled=true");
		});
	}

	@Test
	void mailEnabledWithoutOwnerFails() {
		runner.withPropertyValues(MAIL_ON).withPropertyValues("app.owner-email=").run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.owner-email must be set when app.mail.enabled=true");
		});
	}

	@Test
	void ownerEqualToDemoEmailFails() {
		runner.withPropertyValues(MAIL_ON).withPropertyValues("app.owner-email=DEMO@example.com").run(ctx -> {
			assertThat(ctx).hasFailed();
			assertThat(ctx.getStartupFailure()).rootCause()
				.hasMessageContaining("app.owner-email must not be the demo account");
		});
	}

	@Test
	void mailDisabledNeedsNoCredentials() {
		runner.withPropertyValues("app.mail.enabled=false", "app.mail.password=", "app.owner-email=").run(ctx -> {
			assertThat(ctx).hasNotFailed();
			assertThat(ctx.getBean(AppProperties.class).mail().enabled()).isFalse();
		});
	}

	@Test
	void mailToStringHidesPassword() {
		AppProperties.Mail mail = new AppProperties.Mail(true, "imap.gmail.com", 993, true, "me@gmail.com",
				"s3cret-app-pw", "job-apps", LocalDate.of(2026, 6, 1), 50, 100);
		assertThat(mail.toString()).contains("password=****").doesNotContain("s3cret-app-pw");
		AppProperties p = new AppProperties("UTC", null, null, null, null, "me@gmail.com", mail);
		assertThat(p.toString()).doesNotContain("s3cret-app-pw");
	}

}

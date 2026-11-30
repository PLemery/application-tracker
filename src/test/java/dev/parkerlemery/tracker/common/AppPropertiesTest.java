package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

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
	void blankDemoPasswordIsFineWhenDemoDisabled() {
		runner.withPropertyValues("app.demo.enabled=false", "app.demo.password=").run(ctx -> {
			assertThat(ctx).hasNotFailed();
			assertThat(ctx.getBean(AppProperties.class).demo().enabled()).isFalse();
		});
	}

}

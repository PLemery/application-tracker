package dev.parkerlemery.tracker.common;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed view of the {@code app.*} configuration keys. */
@ConfigurationProperties("app")
public record AppProperties(String defaultTimezone, Registration registration, Jwt jwt, Jobs jobs, Demo demo) {

	public record Registration(boolean enabled) {
	}

	public record Jwt(String secret, Duration ttl) {
	}

	public record Jobs(String token) {
	}

	public record Demo(boolean enabled, String email, String password) {

		public Demo {
			if (enabled && (password == null || password.isBlank())) {
				throw new IllegalArgumentException(
						"app.demo.password must be set when app.demo.enabled=true (set APP_DEMO_PASSWORD)");
			}
			if (enabled) {
				PasswordPolicy.problem(password).ifPresent(problem -> {
					throw new IllegalArgumentException(
							"app.demo.password is not a valid account password: " + problem + " (set APP_DEMO_PASSWORD)");
				});
				if (email == null || email.isBlank()) {
					throw new IllegalArgumentException("app.demo.email must be set when app.demo.enabled=true");
				}
			}
		}

	}

}

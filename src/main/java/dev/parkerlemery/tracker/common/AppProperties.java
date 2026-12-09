package dev.parkerlemery.tracker.common;

import java.time.Duration;
import java.time.LocalDate;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed view of the {@code app.*} configuration keys. */
@ConfigurationProperties("app")
public record AppProperties(String defaultTimezone, Registration registration, Jwt jwt, Jobs jobs, Demo demo,
		String ownerEmail, Mail mail) {

	/**
	 * Mail is read only for the owner, and never for the demo account (which anyone can log in to).
	 */
	public AppProperties {
		if (mail != null && mail.enabled()) {
			if (isBlank(ownerEmail)) {
				throw new IllegalArgumentException(
						"app.owner-email must be set when app.mail.enabled=true (set APP_OWNER_EMAIL)");
			}
			if (demo != null && demo.email() != null && ownerEmail.strip().equalsIgnoreCase(demo.email().strip())) {
				throw new IllegalArgumentException(
						"app.owner-email must not be the demo account (app.demo.email); set APP_OWNER_EMAIL");
			}
		}
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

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

	/**
	 * Gmail over IMAP ({@code app.mail.*}). {@code since} is the backfill start date. The password is
	 * a Gmail app password: {@link #toString()} masks it so it never reaches a log.
	 */
	public record Mail(boolean enabled, String host, int port, boolean ssl, String username, String password,
			String folder, LocalDate since, int fetchBatch, int processBatch) {

		public Mail {
			if (enabled) {
				requireSet(username, "app.mail.username", " (set APP_MAIL_USERNAME)");
				requireSet(password, "app.mail.password", " (set APP_MAIL_PASSWORD)");
				requireSet(host, "app.mail.host", "");
				requireSet(folder, "app.mail.folder", "");
				if (since == null) {
					throw new IllegalArgumentException(
							"app.mail.since must be set when app.mail.enabled=true (set APP_MAIL_SINCE)");
				}
				if (fetchBatch <= 0 || processBatch <= 0) {
					throw new IllegalArgumentException(
							"app.mail.fetch-batch and app.mail.process-batch must be positive");
				}
			}
		}

		private static void requireSet(String value, String key, String hint) {
			if (isBlank(value)) {
				throw new IllegalArgumentException(key + " must be set when app.mail.enabled=true" + hint);
			}
		}

		@Override
		public String toString() {
			return "Mail[enabled=" + enabled + ", host=" + host + ", port=" + port + ", ssl=" + ssl + ", username="
					+ username + ", password=****, folder=" + folder + ", since=" + since + ", fetchBatch="
					+ fetchBatch + ", processBatch=" + processBatch + "]";
		}

	}

}

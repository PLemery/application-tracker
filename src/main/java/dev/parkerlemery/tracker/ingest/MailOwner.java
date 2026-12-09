package dev.parkerlemery.tracker.ingest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.parkerlemery.tracker.auth.User;
import dev.parkerlemery.tracker.auth.UserService;
import dev.parkerlemery.tracker.common.AppProperties;

/** The one account ingested mail belongs to ({@code app.owner-email}); never a demo account. */
@Component
class MailOwner {

	private final UserService users;

	private final String email;

	@Autowired
	MailOwner(UserService users, AppProperties properties) {
		this(users, properties.ownerEmail());
	}

	MailOwner(UserService users, String email) {
		this.users = users;
		this.email = email;
	}

	/**
	 * The owner's user id. Throws {@link IllegalStateException} when {@code app.owner-email} is unset, has no
	 * account, or is a demo account, so the job run is recorded as FAILED.
	 */
	long requireId() {
		if (email == null || email.isBlank()) {
			throw new IllegalStateException("app.owner-email is not set (set APP_OWNER_EMAIL)");
		}
		User user = users.findByEmail(email)
			.orElseThrow(() -> new IllegalStateException(
					"No account for app.owner-email " + email + ": register it before reading mail"));
		if (user.isDemo()) {
			throw new IllegalStateException("app.owner-email " + email + " is a demo account; mail is never read for it");
		}
		return user.getId();
	}

}

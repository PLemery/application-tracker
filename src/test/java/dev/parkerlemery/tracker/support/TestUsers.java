package dev.parkerlemery.tracker.support;

import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;

import dev.parkerlemery.tracker.auth.User;
import dev.parkerlemery.tracker.auth.UserService;

/** Registers fresh users with unique emails. Imported by {@code @IntegrationTest}. */
@TestComponent
public class TestUsers {

	public static final String PASSWORD = "correct-horse-battery";

	private final UserService users;

	TestUsers(UserService users) {
		this.users = users;
	}

	public TestUser create() {
		return create(null);
	}

	/** A user with the given IANA timezone ({@code null} means the app default). */
	public TestUser create(String timezone) {
		User user = users.register("user-" + UUID.randomUUID() + "@test.local", PASSWORD, timezone);
		return new TestUser(user.getId(), user.getEmail(), PASSWORD);
	}

	/** A demo account ({@code users.is_demo}) with a unique email; the demo setting can stay off. */
	public TestUser createDemo() {
		User user = users.createDemoUser("demo-" + UUID.randomUUID() + "@test.local", PASSWORD);
		return new TestUser(user.getId(), user.getEmail(), PASSWORD);
	}

	public record TestUser(long id, String email, String password) {
	}

}

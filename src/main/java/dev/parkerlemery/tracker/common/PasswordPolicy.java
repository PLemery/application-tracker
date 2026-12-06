package dev.parkerlemery.tracker.common;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The account password rules, shared by registration and the startup check on the configured demo
 * password, so the demo can't start with a password its own account creation would refuse.
 */
public final class PasswordPolicy {

	public static final int MIN_LENGTH = 10;

	/** BCrypt only uses the first 72 bytes; Spring Security 7 rejects longer inputs. */
	public static final int MAX_BYTES = 72;

	private PasswordPolicy() {
	}

	/** Why the password is unacceptable, or empty if it is fine. */
	public static Optional<String> problem(String rawPassword) {
		if (rawPassword == null || rawPassword.length() < MIN_LENGTH) {
			return Optional.of("Password must be at least " + MIN_LENGTH + " characters");
		}
		if (rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			return Optional.of("Password must be at most " + MAX_BYTES + " bytes");
		}
		return Optional.empty();
	}

}

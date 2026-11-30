package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
class UserServiceTest {

	@Autowired
	UserService users;

	@Autowired
	PasswordEncoder encoder;

	@Autowired
	AppUserDetailsService userDetails;

	@Autowired
	TestUsers testUsers;

	private static String uniqueLocalPart() {
		return "Parker-" + UUID.randomUUID();
	}

	@Test
	void normalizesEmailAndHashesPassword() {
		String local = uniqueLocalPart();
		User u = users.register("  " + local + "@Example.COM ", "long-enough-pw", null);
		assertThat(u.getEmail()).isEqualTo(local.toLowerCase() + "@example.com");
		assertThat(u.getPasswordHash()).isNotEqualTo("long-enough-pw");
		assertThat(encoder.matches("long-enough-pw", u.getPasswordHash())).isTrue();
		assertThat(u.getTimezone()).isEqualTo("America/New_York");
		assertThat(u.isDemo()).isFalse();
	}

	@Test
	void usesGivenValidTimezone() {
		User u = users.register(uniqueLocalPart() + "@example.com", "long-enough-pw", "Europe/Berlin");
		assertThat(u.getTimezone()).isEqualTo("Europe/Berlin");
		assertThat(users.timezoneOf(u.getId())).hasToString("Europe/Berlin");
	}

	@Test
	void rejectsDuplicateEmailIgnoringCase() {
		String local = uniqueLocalPart().toLowerCase();
		users.register(local + "@y.com", "long-enough-pw", null);
		assertThatThrownBy(() -> users.register(local.toUpperCase() + "@Y.COM", "long-enough-pw", null))
			.isInstanceOf(EmailAlreadyRegisteredException.class);
	}

	@Test
	void rejectsShortPassword() {
		assertThatThrownBy(() -> users.register(uniqueLocalPart() + "@example.com", "short", null))
			.isInstanceOf(BadRequestException.class);
	}

	@Test
	void rejectsPasswordOver72Bytes() {
		assertThatThrownBy(() -> users.register(uniqueLocalPart() + "@example.com", "é".repeat(40), null))
			.isInstanceOf(BadRequestException.class);
	}

	@Test
	void rejectsUnknownTimezone() {
		assertThatThrownBy(() -> users.register(uniqueLocalPart() + "@example.com", "long-enough-pw", "Mars/Olympus"))
			.isInstanceOf(BadRequestException.class);
	}

	@Test
	void userDetailsLookupIgnoresCase() {
		String local = uniqueLocalPart();
		User u = users.register(local + "@example.com", "long-enough-pw", null);
		AppUserPrincipal principal = (AppUserPrincipal) userDetails
			.loadUserByUsername(local.toUpperCase() + "@EXAMPLE.COM");
		assertThat(principal.id()).isEqualTo(u.getId());
		assertThat(principal.getUsername()).isEqualTo(u.getEmail());
		assertThat(principal.isAccountNonLocked()).isTrue();
		assertThat(principal.demo()).isFalse();
	}

	@Test
	void createsDemoUser() {
		User u = users.createDemoUser(uniqueLocalPart() + "@example.com", "long-enough-pw");
		assertThat(u.isDemo()).isTrue();
	}

	@Test
	void testUsersCreatesARegisteredUser() {
		TestUsers.TestUser t = testUsers.create();
		assertThat(t.email()).startsWith("user-").endsWith("@test.local");
		assertThat(t.password()).isEqualTo("correct-horse-battery");
		AppUserPrincipal p = (AppUserPrincipal) userDetails.loadUserByUsername(t.email());
		assertThat(p.id()).isEqualTo(t.id());
		assertThat(encoder.matches(t.password(), p.passwordHash())).isTrue();
	}

}

package dev.parkerlemery.tracker.auth;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loads users by email, ignoring case. A user is {@code locked} while {@link LoginAttemptService} says so. */
@Service
public class AppUserDetailsService implements UserDetailsService {

	private final UserRepository users;

	private final LoginAttemptService loginAttempts;

	AppUserDetailsService(UserRepository users, LoginAttemptService loginAttempts) {
		this.users = users;
		this.loginAttempts = loginAttempts;
	}

	@Override
	@Transactional(readOnly = true)
	public AppUserPrincipal loadUserByUsername(String username) {
		String email = username == null ? "" : username.trim();
		return users.findByEmailIgnoreCase(email)
			.map(user -> AppUserPrincipal.of(user, loginAttempts.isLocked(user.getEmail())))
			.orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

}

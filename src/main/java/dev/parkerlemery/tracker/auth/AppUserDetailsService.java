package dev.parkerlemery.tracker.auth;

import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads users by email, ignoring case. Deliberately not a {@code UserDetailsService} bean: only
 * {@link LoginThrottlingAuthenticationProvider} uses it, after its lockout check.
 */
@Service
public class AppUserDetailsService {

	private final UserRepository users;

	AppUserDetailsService(UserRepository users) {
		this.users = users;
	}

	@Transactional(readOnly = true)
	public AppUserPrincipal loadUserByUsername(String username) {
		String email = username == null ? "" : username.trim();
		return users.findByEmailIgnoreCase(email)
			.map(user -> AppUserPrincipal.of(user, false))
			.orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

}

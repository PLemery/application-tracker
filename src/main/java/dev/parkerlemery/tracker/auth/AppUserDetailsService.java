package dev.parkerlemery.tracker.auth;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loads users by email, ignoring case. Lockout ({@code locked}) is wired in by Task 5. */
@Service
public class AppUserDetailsService implements UserDetailsService {

	private final UserRepository users;

	AppUserDetailsService(UserRepository users) {
		this.users = users;
	}

	@Override
	@Transactional(readOnly = true)
	public AppUserPrincipal loadUserByUsername(String username) {
		String email = username == null ? "" : username.trim();
		return users.findByEmailIgnoreCase(email)
			.map(user -> AppUserPrincipal.of(user, false))
			.orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

}

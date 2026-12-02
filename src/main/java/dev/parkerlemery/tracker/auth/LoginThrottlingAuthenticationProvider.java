package dev.parkerlemery.tracker.auth;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Email/password sign-in for the form and the API. Checks {@link LoginAttemptService} before looking
 * the user up, so a lock is the same {@link LockedException} (same message and status) whether or
 * not the email has an account, and costs no password hashing. Then delegates to a
 * {@link DaoAuthenticationProvider} (unknown emails become a generic bad-credentials failure).
 */
@Component
class LoginThrottlingAuthenticationProvider implements AuthenticationProvider {

	private final LoginAttemptService loginAttempts;

	private final DaoAuthenticationProvider delegate;

	LoginThrottlingAuthenticationProvider(LoginAttemptService loginAttempts, AppUserDetailsService users,
			PasswordEncoder passwordEncoder) {
		this.loginAttempts = loginAttempts;
		this.delegate = new DaoAuthenticationProvider(users::loadUserByUsername);
		this.delegate.setPasswordEncoder(passwordEncoder);
	}

	@Override
	public Authentication authenticate(Authentication authentication) {
		if (loginAttempts.isLocked(authentication.getName(), LoginAttemptService.clientIp(authentication.getDetails()))) {
			throw new LockedException(AuthPageController.LOCKED_MESSAGE);
		}
		return delegate.authenticate(authentication);
	}

	@Override
	public boolean supports(Class<?> authentication) {
		return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
	}

}

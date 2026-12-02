package dev.parkerlemery.tracker.auth;

import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Feeds password sign-in outcomes (form and API) into {@link LoginAttemptService}, with the client IP
 * from the request's {@code WebAuthenticationDetails} (form login sets them; the API login and the
 * post-registration sign-in set them explicitly).
 */
@Component
class AuthEventsListener {

	private final LoginAttemptService loginAttempts;

	AuthEventsListener(LoginAttemptService loginAttempts) {
		this.loginAttempts = loginAttempts;
	}

	@EventListener
	void onFailure(AuthenticationFailureBadCredentialsEvent event) {
		Authentication auth = event.getAuthentication();
		loginAttempts.recordFailure(auth.getName(), LoginAttemptService.clientIp(auth.getDetails()));
	}

	@EventListener
	void onSuccess(AuthenticationSuccessEvent event) {
		// Only email/password sign-ins; bearer-token authentications don't touch the counters.
		if (event.getAuthentication() instanceof UsernamePasswordAuthenticationToken auth) {
			loginAttempts.recordSuccess(auth.getName(), LoginAttemptService.clientIp(auth.getDetails()));
		}
	}

}

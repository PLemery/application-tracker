package dev.parkerlemery.tracker.auth;

import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

/** Feeds password sign-in outcomes (form and API) into {@link LoginAttemptService}. */
@Component
class AuthEventsListener {

	private final LoginAttemptService loginAttempts;

	AuthEventsListener(LoginAttemptService loginAttempts) {
		this.loginAttempts = loginAttempts;
	}

	@EventListener
	void onFailure(AuthenticationFailureBadCredentialsEvent event) {
		loginAttempts.recordFailure(event.getAuthentication().getName());
	}

	@EventListener
	void onSuccess(AuthenticationSuccessEvent event) {
		// Only email/password sign-ins; bearer-token authentications don't touch the counters.
		if (event.getAuthentication() instanceof UsernamePasswordAuthenticationToken auth) {
			loginAttempts.recordSuccess(auth.getName());
		}
	}

}

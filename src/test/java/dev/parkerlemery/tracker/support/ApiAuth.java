package dev.parkerlemery.tracker.support;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import dev.parkerlemery.tracker.auth.AppUserPrincipal;
import dev.parkerlemery.tracker.auth.JwtService;

/** Authenticates API requests as a {@link TestUsers.TestUser}. Imported by {@code @IntegrationTest}. */
@TestComponent
public class ApiAuth {

	private final JwtService jwtService;

	ApiAuth(JwtService jwtService) {
		this.jwtService = jwtService;
	}

	/** Adds {@code Authorization: Bearer <token>} for the given user. */
	public RequestPostProcessor bearer(TestUsers.TestUser user) {
		String token = jwtService.issue(new AppUserPrincipal(user.id(), user.email(), "", false, false));
		return request -> {
			request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
			return request;
		};
	}

}

package dev.parkerlemery.tracker.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import org.springframework.test.web.servlet.request.RequestPostProcessor;

import dev.parkerlemery.tracker.auth.AppUserPrincipal;

/** Authenticates page (session) requests as a {@link TestUsers.TestUser}, as form login would. */
public final class PageAuth {

	private PageAuth() {
	}

	/** Runs the request as the given user, with the same principal type form login produces. */
	public static RequestPostProcessor as(TestUsers.TestUser testUser) {
		return user(new AppUserPrincipal(testUser.id(), testUser.email(), "", false, false));
	}

}

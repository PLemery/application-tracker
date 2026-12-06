package dev.parkerlemery.tracker.auth;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;

/**
 * When a session expires, the CSRF token an htmx POST carries no longer matches, so the
 * {@code CsrfFilter} denies the request before authorization could send it to the login page.
 * For an htmx request from a user who is not signed in, treat that as "please sign in" (401 +
 * {@code HX-Redirect}) so the browser goes to /login. Everything else keeps the default 403.
 */
class HtmxAwareAccessDeniedHandler implements AccessDeniedHandler {

	private final HtmxAwareEntryPoint entryPoint;

	private final AccessDeniedHandler fallback = new AccessDeniedHandlerImpl();

	private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

	private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

	HtmxAwareAccessDeniedHandler(HtmxAwareEntryPoint entryPoint) {
		this.entryPoint = entryPoint;
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
			throws IOException, ServletException {
		if (ex instanceof CsrfException && HtmxAwareEntryPoint.isHtmx(request) && isSignedOut()) {
			entryPoint.commence(request, response, null);
			return;
		}
		fallback.handle(request, response, ex);
	}

	private boolean isSignedOut() {
		var auth = contextHolder.getContext().getAuthentication();
		return auth == null || trustResolver.isAnonymous(auth) || !auth.isAuthenticated();
	}

}

package dev.parkerlemery.tracker.auth;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;

/**
 * Sends unauthenticated page requests to the login page. For htmx requests a plain redirect
 * would make htmx swap the login page into a fragment, so they get 401 with {@code HX-Redirect}
 * instead and htmx navigates the whole window.
 */
public class HtmxAwareEntryPoint implements AuthenticationEntryPoint {

	static final String HX_REQUEST = "HX-Request";

	static final String HX_REDIRECT = "HX-Redirect";

	private final String loginUrl;

	private final LoginUrlAuthenticationEntryPoint redirect;

	public HtmxAwareEntryPoint(String loginUrl) {
		this.loginUrl = loginUrl;
		this.redirect = new LoginUrlAuthenticationEntryPoint(loginUrl);
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException authException) throws IOException, ServletException {
		if (isHtmx(request)) {
			response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
			response.setHeader(HX_REDIRECT, request.getContextPath() + loginUrl);
			return;
		}
		redirect.commence(request, response, authException);
	}

	static boolean isHtmx(HttpServletRequest request) {
		return "true".equals(request.getHeader(HX_REQUEST));
	}

}

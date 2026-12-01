package dev.parkerlemery.tracker.jobs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Admits a request to {@code /internal/**} only when its {@code X-Job-Token} header equals
 * {@code app.jobs.token} (compared in constant time). A blank configured token rejects everything.
 * Not a bean: it is added to the internal security chain only, never registered as a servlet filter.
 */
public class JobTokenFilter extends OncePerRequestFilter {

	public static final String HEADER = "X-Job-Token";

	public static final String AUTHORITY = "JOBS";

	private static final String UNAUTHORIZED_BODY = """
			{"type":"about:blank","title":"Unauthorized","status":401,"detail":"Missing or invalid job token."}""";

	private final byte[] expected;

	private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

	public JobTokenFilter(String configuredToken) {
		this.expected = configuredToken == null || configuredToken.isBlank() ? null
				: configuredToken.getBytes(StandardCharsets.UTF_8);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (!matches(request.getHeader(HEADER))) {
			writeUnauthorized(response);
			return;
		}
		SecurityContext context = contexts.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("job-trigger", null,
				List.of(new SimpleGrantedAuthority(AUTHORITY))));
		contexts.setContext(context);
		chain.doFilter(request, response);
	}

	private boolean matches(String supplied) {
		if (expected == null) {
			return false;
		}
		byte[] actual = (supplied == null ? "" : supplied).getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(expected, actual);
	}

	/** Also the chain's entry point, so any other path to "not authenticated" looks the same. */
	public static void writeUnauthorized(HttpServletResponse response) throws IOException {
		response.setStatus(HttpStatus.UNAUTHORIZED.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.getWriter().write(UNAUTHORIZED_BODY);
	}

}

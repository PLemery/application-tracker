package dev.parkerlemery.tracker.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import javax.crypto.SecretKey;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import dev.parkerlemery.tracker.common.ApiRequestSizeFilter;
import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.jobs.JobTokenFilter;

/**
 * Filter chains. Order 1 is the token-guarded jobs endpoints; order 2 is the stateless
 * JWT API; order 3 is the web UI.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

	/**
	 * Triggered jobs: only the {@code X-Job-Token} header admits a request; sessions and JWTs are
	 * ignored. The filter is created here, not as a bean, so it never runs as a global servlet filter.
	 */
	@Bean
	@Order(1)
	SecurityFilterChain internalChain(HttpSecurity http, AppProperties properties) throws Exception {
		String token = properties.jobs() == null ? null : properties.jobs().token();
		http.securityMatcher("/internal/**")
			.authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority(JobTokenFilter.AUTHORITY))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.csrf(csrf -> csrf.disable())
			.requestCache(cache -> cache.disable())
			.logout(logout -> logout.disable())
			.exceptionHandling(ex -> ex
				.authenticationEntryPoint((request, response, e) -> JobTokenFilter.writeUnauthorized(response))
				.accessDeniedHandler((request, response, e) -> JobTokenFilter.writeUnauthorized(response)))
			.addFilterBefore(new JobTokenFilter(token), AuthorizationFilter.class);
		return http.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain apiChain(HttpSecurity http) throws Exception {
		http.securityMatcher("/api/**")
			.authorizeHttpRequests(auth -> auth
				// Only these two: "/api/v1/auth/**" would also expose /me.
				.requestMatchers("/api/v1/auth/register", "/api/v1/auth/login").permitAll()
				.anyRequest().authenticated())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.csrf(csrf -> csrf.disable())
			.oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
			// First in the chain: an oversized body is refused before anything else runs.
			.addFilterBefore(new ApiRequestSizeFilter(), DisableEncodeUrlFilter.class);
		return http.build();
	}

	/**
	 * Where a sign-in lands when no page was saved (form login, registration, the brand link and
	 * {@code /}). A user sent to the login page from a deep link still returns to that link.
	 */
	static final String HOME = "/dashboard";

	/** Applied to every web page; Swagger UI needs inline scripts and styles, so it is exempt. */
	static final String CONTENT_SECURITY_POLICY = "default-src 'self'; img-src 'self' data:; style-src 'self'; "
			+ "script-src 'self'; object-src 'none'; frame-ancestors 'none'; form-action 'self'; base-uri 'self'";

	/** The server-rendered UI: session cookie, form login, CSRF on. */
	@Bean
	@Order(3)
	SecurityFilterChain webChain(HttpSecurity http) throws Exception {
		HtmxAwareEntryPoint entryPoint = new HtmxAwareEntryPoint("/login");
		http
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/login", "/register", "/css/**", "/js/**", "/vendor/**", "/favicon.ico",
						"/actuator/health", "/actuator/health/**", "/swagger-ui.html", "/swagger-ui/**",
						"/v3/api-docs/**", "/error")
				.permitAll()
				.anyRequest().authenticated())
			.formLogin(form -> form
				.loginPage("/login")
				.usernameParameter("email")
				.defaultSuccessUrl(HOME)
				.failureUrl("/login?error"))
			.logout(logout -> logout.logoutUrl("/logout").logoutSuccessUrl("/login?logout"))
			.requestCache(cache -> cache.requestCache(pageRequestCache()))
			.exceptionHandling(ex -> ex.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(new HtmxAwareAccessDeniedHandler(entryPoint)))
			.headers(headers -> headers
				.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
						new NegatedRequestMatcher(swaggerPaths()),
						new StaticHeadersWriter("Content-Security-Policy", CONTENT_SECURITY_POLICY)))
				.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN)));
		return http.build();
	}

	private static RequestMatcher swaggerPaths() {
		PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
		return new OrRequestMatcher(paths.matcher("/swagger-ui/**"), paths.matcher("/swagger-ui.html"),
				paths.matcher("/v3/api-docs/**"));
	}

	/**
	 * Remembers the page a signed-out user asked for so login can return there, but never an htmx
	 * request: its URL may serve a fragment, which must not become the post-login landing page.
	 */
	private static HttpSessionRequestCache pageRequestCache() {
		HttpSessionRequestCache cache = new HttpSessionRequestCache();
		cache.setRequestMatcher(request -> "GET".equals(request.getMethod()) && !HtmxAwareEntryPoint.isHtmx(request));
		return cache;
	}

	/** Fails startup when {@code app.jwt.secret} is not Base64 of at least 32 bytes. */
	@Bean
	JwtEncoder jwtEncoder(AppProperties properties) {
		return NimbusJwtEncoder.withSecretKey(JwtService.signingKey(properties.jwt().secret())).build();
	}

	@Bean
	JwtDecoder jwtDecoder(AppProperties properties, Clock clock) {
		SecretKey key = JwtService.signingKey(properties.jwt().secret());
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
		// Expiry is checked against the injected Clock, not the system clock. The timestamp
		// validator skips a missing exp, so a token without one is rejected separately.
		JwtTimestampValidator timestamps = new JwtTimestampValidator();
		timestamps.setClock(clock);
		JwtClaimValidator<Instant> expRequired = new JwtClaimValidator<>(JwtClaimNames.EXP, Objects::nonNull);
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, expRequired));
		return decoder;
	}

}

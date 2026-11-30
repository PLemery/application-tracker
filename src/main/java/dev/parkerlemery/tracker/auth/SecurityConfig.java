package dev.parkerlemery.tracker.auth;

import java.time.Clock;

import javax.crypto.SecretKey;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

import dev.parkerlemery.tracker.common.AppProperties;

/**
 * Filter chains. Order 1 is reserved for the jobs endpoints (Task 17); order 2 is the stateless
 * JWT API; order 3 is the web UI (a placeholder here, replaced in Task 5).
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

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
			.oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
		return http.build();
	}

	/** Placeholder web chain; Task 5 replaces it with the real form login. */
	@Bean
	@Order(3)
	SecurityFilterChain webChain(HttpSecurity http) throws Exception {
		http
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/actuator/health", "/actuator/health/**", "/swagger-ui/**", "/v3/api-docs/**",
						"/swagger-ui.html")
				.permitAll()
				.anyRequest().authenticated())
			.formLogin(Customizer.withDefaults());
		return http.build();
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
		// Expiry is checked against the injected Clock, not the system clock.
		JwtTimestampValidator timestamps = new JwtTimestampValidator();
		timestamps.setClock(clock);
		decoder.setJwtValidator(timestamps);
		return decoder;
	}

}

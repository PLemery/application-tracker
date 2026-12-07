package dev.parkerlemery.tracker.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import dev.parkerlemery.tracker.common.AppProperties;

/** Key building (startup check) and token contents, without a Spring context. */
class JwtServiceTest {

	private static final String SECRET_32 = Base64.getEncoder().encodeToString(new byte[32]);

	@Test
	void keyShorterThan32BytesIsRejected() {
		String secret31 = Base64.getEncoder().encodeToString(new byte[31]);
		assertThatThrownBy(() -> JwtService.signingKey(secret31)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("at least 32 bytes");
	}

	@Test
	void nonBase64SecretIsRejected() {
		assertThatThrownBy(() -> JwtService.signingKey("not base64 !!")).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Base64");
	}

	@Test
	void blankSecretIsRejected() {
		assertThatThrownBy(() -> JwtService.signingKey(" ")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> JwtService.signingKey(null)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void key32BytesIsAccepted() {
		SecretKey key = JwtService.signingKey(SECRET_32);
		assertThat(key.getEncoded()).hasSize(32);
		assertThat(key.getAlgorithm()).isEqualTo("HmacSHA256");
	}

	@Test
	void issuesHs256TokenWithSubjectEmailAndExpiry() {
		Instant now = Instant.parse("2026-11-30T12:00:00Z");
		SecretKey key = JwtService.signingKey(SECRET_32);
		AppProperties props = new AppProperties("America/New_York", new AppProperties.Registration(true),
				new AppProperties.Jwt(SECRET_32, Duration.ofHours(2)), new AppProperties.Jobs("t"),
				new AppProperties.Demo(false, "demo@example.com", null), null, null);
		JwtService service = new JwtService(NimbusJwtEncoder.withSecretKey(key).build(), props,
				Clock.fixed(now, ZoneOffset.UTC));

		String token = service.issue(new AppUserPrincipal(42L, "a@b.c", "hash", false, false));

		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).build();
		decoder.setJwtValidator(jwt -> org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success());
		Jwt jwt = decoder.decode(token);
		assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
		assertThat(jwt.getSubject()).isEqualTo("42");
		assertThat(jwt.getClaimAsString("email")).isEqualTo("a@b.c");
		assertThat(jwt.getIssuedAt()).isEqualTo(now);
		assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(Duration.ofHours(2)));
		assertThat(service.ttl()).isEqualTo(Duration.ofHours(2));
	}

}

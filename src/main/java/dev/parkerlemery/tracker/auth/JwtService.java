package dev.parkerlemery.tracker.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import dev.parkerlemery.tracker.common.AppProperties;

/** Issues HS256 access tokens for the JSON API: {@code sub} = user id, claim {@code email}. */
@Service
public class JwtService {

	static final int MIN_KEY_BYTES = 32;

	private final JwtEncoder encoder;

	private final Duration ttl;

	private final Clock clock;

	JwtService(JwtEncoder encoder, AppProperties properties, Clock clock) {
		this.encoder = encoder;
		this.ttl = properties.jwt().ttl();
		this.clock = clock;
	}

	public String issue(AppUserPrincipal user) {
		Instant now = clock.instant();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(Long.toString(user.id()))
			.claim("email", user.email())
			.issuedAt(now)
			.expiresAt(now.plus(ttl))
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	public Duration ttl() {
		return ttl;
	}

	/**
	 * Builds the HMAC-SHA256 key from {@code app.jwt.secret} (Base64). Fails startup when the
	 * secret is missing, not Base64, or shorter than 32 bytes after decoding.
	 */
	static SecretKey signingKey(String base64Secret) {
		if (base64Secret == null || base64Secret.isBlank()) {
			throw new IllegalStateException("app.jwt.secret must be set (Base64, at least " + MIN_KEY_BYTES
					+ " bytes after decoding; set APP_JWT_SECRET)");
		}
		byte[] bytes;
		try {
			bytes = Base64.getDecoder().decode(base64Secret.trim());
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException("app.jwt.secret must be Base64 encoded", ex);
		}
		if (bytes.length < MIN_KEY_BYTES) {
			throw new IllegalStateException("app.jwt.secret must decode to at least " + MIN_KEY_BYTES
					+ " bytes, but decodes to " + bytes.length);
		}
		return new SecretKeySpec(bytes, "HmacSHA256");
	}

}

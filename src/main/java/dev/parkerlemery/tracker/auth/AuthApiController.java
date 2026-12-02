package dev.parkerlemery.tracker.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1/auth")
class AuthApiController {

	private final UserService userService;

	private final JwtService jwtService;

	private final AuthenticationConfiguration authenticationConfiguration;

	private final AppProperties properties;

	AuthApiController(UserService userService, JwtService jwtService,
			AuthenticationConfiguration authenticationConfiguration, AppProperties properties) {
		this.userService = userService;
		this.jwtService = jwtService;
		this.authenticationConfiguration = authenticationConfiguration;
		this.properties = properties;
	}

	/** Public, so the docs show no security requirement (the global one is bearer auth). */
	@PostMapping("/register")
	@SecurityRequirements
	@ResponseStatus(HttpStatus.CREATED)
	UserResponse register(@RequestBody RegisterRequest request) {
		if (!properties.registration().enabled()) {
			ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
					"New accounts cannot be created on this server.");
			problem.setTitle("Registration is disabled");
			throw new ErrorResponseException(HttpStatus.FORBIDDEN, problem, null);
		}
		// Ruling R2: the entity is mapped to the response record immediately.
		User user = userService.register(request.email(), request.password(), request.timezone());
		return new UserResponse(user.getId(), user.getEmail());
	}

	@PostMapping("/login")
	@SecurityRequirements
	TokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) throws Exception {
		// The shared manager publishes authentication events (used by the lockout in Task 5).
		AuthenticationManager manager = authenticationConfiguration.getAuthenticationManager();
		UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken
			.unauthenticated(request.email(), request.password());
		// The client IP for the lockout, as form login records it.
		token.setDetails(new WebAuthenticationDetails(httpRequest));
		Authentication auth = manager.authenticate(token);
		AppUserPrincipal principal = (AppUserPrincipal) auth.getPrincipal();
		return new TokenResponse(jwtService.issue(principal), "Bearer", jwtService.ttl().toSeconds());
	}

	@GetMapping("/me")
	UserResponse me(@CurrentUserId long userId, @AuthenticationPrincipal Jwt jwt) {
		return new UserResponse(userId, jwt.getClaimAsString("email"));
	}

	record RegisterRequest(String email, String password, String timezone) {
	}

	record LoginRequest(@NotBlank String email, @NotBlank String password) {
	}

	record UserResponse(long id, String email) {
	}

	record TokenResponse(String accessToken, String tokenType, long expiresIn) {
	}

}

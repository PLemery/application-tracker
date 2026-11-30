package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;

/** Plain unit test of the advice; the MVC wiring is covered by {@code AuthApiTest}. */
class ApiExceptionHandlerTest {

	private final ApiExceptionHandler handler = new ApiExceptionHandler();

	@Test
	void notFoundBecomes404ProblemDetail() {
		ProblemDetail pd = handler.handle(new NotFoundException("Application"));
		assertThat(pd.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
		assertThat(pd.getDetail()).isEqualTo("Application not found");
	}

	@Test
	void conflictBecomes409() {
		ProblemDetail pd = handler.handle(new ConflictException("Already exists"));
		assertThat(pd.getStatus()).isEqualTo(409);
		assertThat(pd.getDetail()).isEqualTo("Already exists");
	}

	@Test
	void badRequestBecomes400() {
		ProblemDetail pd = handler.handle(new BadRequestException("Nope"));
		assertThat(pd.getStatus()).isEqualTo(400);
		assertThat(pd.getDetail()).isEqualTo("Nope");
	}

	@Test
	void optimisticLockBecomes409() {
		ProblemDetail pd = handler.handle(new ObjectOptimisticLockingFailureException("JobApplication", 1L));
		assertThat(pd.getStatus()).isEqualTo(409);
		assertThat(pd.getDetail()).isEqualTo("This application was changed elsewhere. Reload and try again.");
	}

	@Test
	void lockedBecomes429() {
		ProblemDetail pd = handler.handle(new LockedException("locked"));
		assertThat(pd.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
	}

	@Test
	void unexpectedExceptionBecomesGeneric500WithoutInternals() {
		ProblemDetail pd = handler.handleUnexpected(new IllegalStateException("secret internal detail: SELECT * FROM users"));
		assertThat(pd.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
		assertThat(pd.getDetail()).isEqualTo("Something went wrong on our side. Please try again.");
		assertThat(String.valueOf(pd.getProperties())).doesNotContain("secret");
	}

	@Test
	void accessDeniedBecomes403() {
		ProblemDetail pd = handler.handle(new AccessDeniedException("nope"));
		assertThat(pd.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
	}

	@Test
	void badCredentialsBecomes401() {
		ProblemDetail pd = handler.handle(new BadCredentialsException("Bad credentials"));
		assertThat(pd.getStatus()).isEqualTo(401);
		assertThat(pd.getDetail()).isEqualTo("Invalid email or password.");
	}

}

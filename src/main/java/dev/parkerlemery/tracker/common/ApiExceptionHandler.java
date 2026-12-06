package dev.parkerlemery.tracker.common;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps exceptions from {@code @RestController}s to RFC 9457 {@link ProblemDetail}s. Spring MVC's
 * built-in exceptions (unreadable body, type mismatch, ...) are handled by the superclass.
 */
@RestControllerAdvice(annotations = RestController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	/** Also shown by the pages ({@link PageExceptionHandler}, the detail page status panel). */
	public static final String OPTIMISTIC_LOCK_DETAIL = "This application was changed elsewhere. Reload and try again.";

	/** Same wording as the login page, so both clients tell the user how long to wait. */
	static final String LOCKED_DETAIL = "Too many attempts. Try again in 15 minutes.";

	static final String INVALID_VALUE_MESSAGE = "Invalid value.";

	static final String UNEXPECTED_DETAIL = "Something went wrong on our side. Please try again.";

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler
	ProblemDetail handle(NotFoundException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(ConflictException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(BadRequestException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
	}

	@ExceptionHandler
	ProblemDetail handle(ObjectOptimisticLockingFailureException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, OPTIMISTIC_LOCK_DETAIL);
	}

	@ExceptionHandler
	ProblemDetail handle(LockedException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, LOCKED_DETAIL);
	}

	@ExceptionHandler
	ProblemDetail handle(AuthenticationException ex) {
		String detail = ex instanceof BadCredentialsException ? "Invalid email or password." : "Authentication required.";
		return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, detail);
	}

	@ExceptionHandler
	ProblemDetail handle(AccessDeniedException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Access denied.");
	}

	/**
	 * Last resort for anything not mapped above (Spring MVC's own exceptions are matched more
	 * specifically by the superclass). Logs the full exception; the client sees no internals.
	 */
	@ExceptionHandler(Exception.class)
	ProblemDetail handleUnexpected(Exception ex) {
		log.error("Unhandled exception in API request", ex);
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_DETAIL);
	}

	/** A chunked body that grew past {@link ApiRequestSizeFilter}'s cap while being read. */
	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t instanceof ApiRequestSizeFilter.TooLargeException) {
				ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE,
						ApiRequestSizeFilter.DETAIL);
				return handleExceptionInternal(ex, body, headers, HttpStatus.CONTENT_TOO_LARGE, request);
			}
		}
		return super.handleHttpMessageNotReadable(ex, headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail body = ex.getBody();
		body.setProperty("errors", fieldErrors(ex.getBindingResult().getFieldErrors()));
		return handleExceptionInternal(ex, body, headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request parameters.");
		List<Map<String, String>> errors = ex.getParameterValidationResults()
			.stream()
			.flatMap(result -> result.getResolvableErrors()
				.stream()
				.map(error -> Map.of("field", parameterName(result.getMethodParameter().getParameterName()),
						"message", String.valueOf(error.getDefaultMessage()))))
			.toList();
		body.setProperty("errors", errors);
		return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
	}

	/**
	 * A binding failure (e.g. an unknown enum in a query parameter) has a conversion message naming
	 * Java types, so clients get {@value #INVALID_VALUE_MESSAGE} instead.
	 */
	private static List<Map<String, String>> fieldErrors(List<FieldError> errors) {
		return errors.stream()
			.map(error -> Map.of("field", error.getField(), "message",
					error.isBindingFailure() ? INVALID_VALUE_MESSAGE : String.valueOf(error.getDefaultMessage())))
			.toList();
	}

	private static String parameterName(String name) {
		return name == null ? "" : name;
	}

}

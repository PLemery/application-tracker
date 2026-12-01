package dev.parkerlemery.tracker.common;

import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.ModelAndView;

/**
 * Error pages for the server-rendered UI. {@code @RestController}s also match
 * {@code annotations = Controller.class}, but {@link ApiExceptionHandler} has the highest precedence
 * and handles their exceptions first. Anything not handled here goes to Boot's {@code /error},
 * which renders the same {@code error.html} from its {@code status} attribute.
 */
@ControllerAdvice(annotations = Controller.class)
class PageExceptionHandler {

	@ExceptionHandler
	ModelAndView handle(NotFoundException ex) {
		return errorPage(HttpStatus.NOT_FOUND);
	}

	/** A query parameter that does not bind, such as {@code ?status=HIRED}. */
	@ExceptionHandler
	ModelAndView handle(MethodArgumentNotValidException ex) {
		return errorPage(HttpStatus.BAD_REQUEST);
	}

	/** A path variable or request parameter of the wrong type, such as a hidden id that is not a number. */
	@ExceptionHandler
	ModelAndView handle(MethodArgumentTypeMismatchException ex) {
		return errorPage(HttpStatus.BAD_REQUEST);
	}

	/** Two saves of the same application at once (two tabs, a double submit): the loser gets a 409. */
	@ExceptionHandler
	ModelAndView handle(ObjectOptimisticLockingFailureException ex) {
		ModelAndView view = errorPage(HttpStatus.CONFLICT);
		view.addObject("detail", ApiExceptionHandler.OPTIMISTIC_LOCK_DETAIL);
		return view;
	}

	private static ModelAndView errorPage(HttpStatus status) {
		ModelAndView view = new ModelAndView("error", status);
		view.addObject("status", status.value());
		return view;
	}

}

package dev.parkerlemery.tracker.support;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import dev.parkerlemery.tracker.common.NotFoundException;

/** Test-only page that throws {@link NotFoundException}, to exercise the page error handling. */
@Controller
class ErrorProbeController {

	@GetMapping("/test-support/not-found")
	String notFound() {
		throw new NotFoundException("Application");
	}

}

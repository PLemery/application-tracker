package dev.parkerlemery.tracker.jobs;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * Called by the GitHub Actions schedule ({@code .github/workflows/jobs.yml}); guarded by
 * {@link JobTokenFilter}. A failing job surfaces as a generic 500 so the Action run fails. Hidden
 * from the OpenAPI docs: it is internal, not part of the public API.
 */
@Hidden
@RestController
class JobTriggerController {

	private final JobRunner runner;

	JobTriggerController(JobRunner runner) {
		this.runner = runner;
	}

	@PostMapping("/internal/jobs/{name}")
	JobRunResult trigger(@PathVariable String name) {
		return runner.run(name);
	}

}

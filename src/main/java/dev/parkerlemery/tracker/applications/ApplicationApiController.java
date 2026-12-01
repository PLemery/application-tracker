package dev.parkerlemery.tracker.applications;

import java.util.List;
import java.util.Set;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1/applications")
class ApplicationApiController {

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	private final ApplicationQueryRepository queries;

	ApplicationApiController(JobApplicationService applications, ApplicationStatusService statuses,
			ApplicationQueryRepository queries) {
		this.applications = applications;
		this.statuses = statuses;
		this.queries = queries;
	}

	/**
	 * Lists and searches. {@code status} is repeatable; an unknown status or sort is a 400. A page
	 * below 0 is treated as 0 and the size is clamped to 1..100.
	 */
	@GetMapping
	ApplicationPage list(@CurrentUserId long userId,
			@RequestParam(name = "status", required = false) Set<ApplicationStatus> statuses,
			@RequestParam(required = false) String q, @RequestParam(required = false) ApplicationSort sort,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + ApplicationSearch.DEFAULT_SIZE) int size) {
		return queries.search(userId, new ApplicationSearch(statuses, q, sort, page, size));
	}

	@PostMapping
	ResponseEntity<ApplicationDetails> create(@CurrentUserId long userId,
			@Valid @RequestBody CreateApplicationCommand command) {
		ApplicationDetails created = applications.create(userId, command);
		var location = ServletUriComponentsBuilder.fromCurrentRequest()
			.path("/{id}")
			.buildAndExpand(created.id())
			.toUri();
		return ResponseEntity.created(location).body(created);
	}

	@GetMapping("/{id}")
	ApplicationDetails get(@CurrentUserId long userId, @PathVariable long id) {
		return applications.get(userId, id);
	}

	/** Unknown properties such as {@code status} are ignored: PUT never changes the status. */
	@PutMapping("/{id}")
	ApplicationDetails update(@CurrentUserId long userId, @PathVariable long id,
			@Valid @RequestBody UpdateApplicationCommand command) {
		return applications.update(userId, id, command);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@CurrentUserId long userId, @PathVariable long id) {
		applications.delete(userId, id);
	}

	/** A state-machine move, or with {@code correction: true} a correction to any other status. */
	@PatchMapping("/{id}/status")
	ApplicationDetails changeStatus(@CurrentUserId long userId, @PathVariable long id,
			@Valid @RequestBody StatusChangeRequest request) {
		if (request.correction()) {
			return statuses.correctStatus(userId, id, request.status(), request.occurredAt());
		}
		return statuses.changeStatus(userId, id, request.status(), request.occurredAt(), request.expectedStatus());
	}

	@PostMapping("/{id}/status/undo")
	ApplicationDetails undo(@CurrentUserId long userId, @PathVariable long id) {
		return statuses.undoLastChange(userId, id);
	}

	@GetMapping("/{id}/history")
	List<StatusChangeView> history(@CurrentUserId long userId, @PathVariable long id) {
		return statuses.history(userId, id);
	}

}

package dev.parkerlemery.tracker.applications;

import java.util.List;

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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1/applications")
class ApplicationApiController {

	private final JobApplicationService applications;

	private final ApplicationStatusService statuses;

	ApplicationApiController(JobApplicationService applications, ApplicationStatusService statuses) {
		this.applications = applications;
		this.statuses = statuses;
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

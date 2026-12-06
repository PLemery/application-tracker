package dev.parkerlemery.tracker.interviews;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1")
class InterviewApiController {

	private final InterviewService interviews;

	InterviewApiController(InterviewService interviews) {
		this.interviews = interviews;
	}

	@GetMapping("/applications/{id}/interviews")
	List<InterviewView> list(@CurrentUserId long userId, @PathVariable long id) {
		return interviews.list(userId, id);
	}

	@PostMapping("/applications/{id}/interviews")
	@ResponseStatus(HttpStatus.CREATED)
	InterviewView create(@CurrentUserId long userId, @PathVariable long id,
			@Valid @RequestBody InterviewRequest request) {
		return interviews.create(userId, id, request);
	}

	@PutMapping("/interviews/{id}")
	InterviewView update(@CurrentUserId long userId, @PathVariable long id,
			@Valid @RequestBody InterviewRequest request) {
		return interviews.update(userId, id, request);
	}

	@DeleteMapping("/interviews/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@CurrentUserId long userId, @PathVariable long id) {
		interviews.delete(userId, id);
	}

}

package dev.parkerlemery.tracker.resumes;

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
@RequestMapping("/api/v1/resumes")
class ResumeApiController {

	private final ResumeService resumes;

	ResumeApiController(ResumeService resumes) {
		this.resumes = resumes;
	}

	@GetMapping
	List<ResumeView> list(@CurrentUserId long userId) {
		return resumes.list(userId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ResumeView create(@CurrentUserId long userId, @Valid @RequestBody ResumeRequest request) {
		return resumes.create(userId, request);
	}

	@PutMapping("/{id}")
	ResumeView update(@CurrentUserId long userId, @PathVariable long id, @Valid @RequestBody ResumeRequest request) {
		return resumes.update(userId, id, request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@CurrentUserId long userId, @PathVariable long id) {
		resumes.delete(userId, id);
	}

}

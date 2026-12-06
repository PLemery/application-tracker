package dev.parkerlemery.tracker.companies;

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
class ContactApiController {

	private final ContactService contacts;

	ContactApiController(ContactService contacts) {
		this.contacts = contacts;
	}

	@GetMapping("/companies/{companyId}/contacts")
	List<ContactView> list(@CurrentUserId long userId, @PathVariable long companyId) {
		return contacts.list(userId, companyId);
	}

	@PostMapping("/companies/{companyId}/contacts")
	@ResponseStatus(HttpStatus.CREATED)
	ContactView create(@CurrentUserId long userId, @PathVariable long companyId,
			@Valid @RequestBody ContactRequest request) {
		return contacts.create(userId, companyId, request);
	}

	@PutMapping("/contacts/{id}")
	ContactView update(@CurrentUserId long userId, @PathVariable long id, @Valid @RequestBody ContactRequest request) {
		return contacts.update(userId, id, request);
	}

	@DeleteMapping("/contacts/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@CurrentUserId long userId, @PathVariable long id) {
		contacts.delete(userId, id);
	}

}

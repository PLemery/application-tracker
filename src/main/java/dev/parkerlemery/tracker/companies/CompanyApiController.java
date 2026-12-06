package dev.parkerlemery.tracker.companies;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.parkerlemery.tracker.common.CurrentUserId;

@RestController
@RequestMapping("/api/v1/companies")
class CompanyApiController {

	private final CompanyService companies;

	CompanyApiController(CompanyService companies) {
		this.companies = companies;
	}

	@GetMapping
	List<CompanyView> list(@CurrentUserId long userId) {
		return companies.list(userId);
	}

	@GetMapping("/{id}")
	CompanyView get(@CurrentUserId long userId, @PathVariable long id) {
		return companies.get(userId, id);
	}

	@PutMapping("/{id}")
	CompanyView update(@CurrentUserId long userId, @PathVariable long id, @Valid @RequestBody CompanyUpdate update) {
		return companies.update(userId, id, update);
	}

}

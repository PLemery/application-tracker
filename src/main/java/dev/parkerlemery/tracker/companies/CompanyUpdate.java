package dev.parkerlemery.tracker.companies;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

public record CompanyUpdate(@NotBlank @Size(max = 200) String name, @Size(max = 253) String domain,
		@HttpUrl @Size(max = 2000) String website) {
}

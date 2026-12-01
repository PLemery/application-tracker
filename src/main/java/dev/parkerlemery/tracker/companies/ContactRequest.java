package dev.parkerlemery.tracker.companies;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

public record ContactRequest(@NotBlank @Size(max = 200) String name, @Email @Size(max = 320) String email,
		@Size(max = 200) String role, @HttpUrl @Size(max = 2000) String linkedinUrl) {
}

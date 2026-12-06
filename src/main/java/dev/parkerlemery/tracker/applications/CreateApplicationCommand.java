package dev.parkerlemery.tracker.applications;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

/**
 * Also the {@code POST /api/v1/applications} request body. {@code initialStatus} defaults to
 * {@code SAVED} and {@code initialStatusAt} to now. Blank optional strings are stored as null.
 */
public record CreateApplicationCommand(@NotBlank @Size(max = 200) String companyName,
		@NotBlank @Size(max = 200) String title, @HttpUrl @Size(max = 2000) String jobUrl,
		@Size(max = 200) String location, FoundVia foundVia, Long resumeId, @PositiveOrZero Integer salaryMin,
		@PositiveOrZero Integer salaryMax,
		@Pattern(regexp = ApplicationFields.CURRENCY_REGEX, flags = Pattern.Flag.CASE_INSENSITIVE,
				message = ApplicationFields.CURRENCY_MESSAGE) String salaryCurrency,
		SalaryPeriod salaryPeriod, @Size(max = 20_000) String notes, @Size(max = 100_000) String descriptionSnapshot,
		ApplicationStatus initialStatus, Instant initialStatusAt) {

	public CreateApplicationCommand withInitial(ApplicationStatus status, Instant at) {
		return new CreateApplicationCommand(companyName, title, jobUrl, location, foundVia, resumeId, salaryMin,
				salaryMax, salaryCurrency, salaryPeriod, notes, descriptionSnapshot, status, at);
	}

	ApplicationFields fields() {
		return new ApplicationFields(companyName, title, jobUrl, location, foundVia, resumeId, salaryMin, salaryMax,
				salaryCurrency, salaryPeriod, notes, descriptionSnapshot);
	}

}

package dev.parkerlemery.tracker.applications;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.common.HttpUrl;

/**
 * Also the {@code PUT /api/v1/applications/{id}} request body (full replacement of the editable
 * fields). Deliberately has no status: status changes go only through the status service, and an
 * unknown {@code status} JSON property is ignored.
 */
public record UpdateApplicationCommand(@NotBlank @Size(max = 200) String companyName,
		@NotBlank @Size(max = 200) String title, @HttpUrl @Size(max = 2000) String jobUrl,
		@Size(max = 200) String location, FoundVia foundVia, Long resumeId, @PositiveOrZero Integer salaryMin,
		@PositiveOrZero Integer salaryMax,
		@Pattern(regexp = ApplicationFields.CURRENCY_REGEX, flags = Pattern.Flag.CASE_INSENSITIVE,
				message = ApplicationFields.CURRENCY_MESSAGE) String salaryCurrency,
		SalaryPeriod salaryPeriod, @Size(max = 20_000) String notes, @Size(max = 100_000) String descriptionSnapshot) {

	ApplicationFields fields() {
		return new ApplicationFields(companyName, title, jobUrl, location, foundVia, resumeId, salaryMin, salaryMax,
				salaryCurrency, salaryPeriod, notes, descriptionSnapshot);
	}

}

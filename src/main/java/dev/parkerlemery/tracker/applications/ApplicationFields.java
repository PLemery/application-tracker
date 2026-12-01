package dev.parkerlemery.tracker.applications;

import java.util.Locale;

import dev.parkerlemery.tracker.common.BadRequestException;

/**
 * The editable fields shared by create and update, normalized: strings stripped, blank optional
 * strings null, currency uppercased. The constructor re-checks the rules the DB enforces, so a
 * caller that skipped Bean Validation gets a 400 instead of a constraint-violation 500.
 */
record ApplicationFields(String companyName, String title, String jobUrl, String location, FoundVia foundVia,
		Long resumeId, Integer salaryMin, Integer salaryMax, String salaryCurrency, SalaryPeriod salaryPeriod,
		String notes, String descriptionSnapshot) {

	/** Three letters (uppercased before storing), or blank for none. */
	static final String CURRENCY_REGEX = "^[A-Z]{3}$|^\\s*$";

	static final String CURRENCY_MESSAGE = "must be a 3-letter currency code such as USD";

	ApplicationFields {
		title = blankToNull(title);
		if (title == null) {
			throw new BadRequestException("Title is required");
		}
		jobUrl = blankToNull(jobUrl);
		location = blankToNull(location);
		salaryCurrency = blankToNull(salaryCurrency);
		if (salaryCurrency != null) {
			salaryCurrency = salaryCurrency.toUpperCase(Locale.ROOT);
			if (!salaryCurrency.matches("^[A-Z]{3}$")) {
				throw new BadRequestException("Salary currency must be a 3-letter currency code such as USD");
			}
		}
		if ((salaryMin != null && salaryMin < 0) || (salaryMax != null && salaryMax < 0)) {
			throw new BadRequestException("Salary cannot be negative");
		}
		if (salaryMin != null && salaryMax != null && salaryMin > salaryMax) {
			throw new BadRequestException("Minimum salary cannot be greater than maximum salary");
		}
		// Free text keeps its formatting; only an all-blank value becomes null.
		notes = notes == null || notes.isBlank() ? null : notes;
		descriptionSnapshot = descriptionSnapshot == null || descriptionSnapshot.isBlank() ? null
				: descriptionSnapshot;
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

}

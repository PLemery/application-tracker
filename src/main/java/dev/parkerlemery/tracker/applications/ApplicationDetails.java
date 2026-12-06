package dev.parkerlemery.tracker.applications;

import java.time.Instant;

public record ApplicationDetails(long id, long companyId, String companyName, Long resumeId, String resumeLabel,
		String title, String jobUrl, String location, FoundVia foundVia, ApplicationStatus status, Integer salaryMin,
		Integer salaryMax, String salaryCurrency, SalaryPeriod salaryPeriod, String notes, String descriptionSnapshot,
		Instant appliedAt, Instant lastStatusChangeAt, Instant createdAt, Instant updatedAt, long version) {
}

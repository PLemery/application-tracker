package dev.parkerlemery.tracker.ingest;

import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/**
 * The user's answer to an email waiting for review, also the {@code POST /api/v1/inbox/{id}/accept} body. Exactly
 * one target: an existing {@code applicationId}, or a new application named by {@code newCompanyName} and
 * {@code newTitle}. {@code status} null means link only (for a new application: {@code APPLIED}).
 */
public record AcceptCommand(Long applicationId, ApplicationStatus status, @Size(max = 200) String newCompanyName,
		@Size(max = 200) String newTitle) {
}

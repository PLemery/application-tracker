package dev.parkerlemery.tracker.applications;

import java.time.Instant;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * The {@code PATCH /api/v1/applications/{id}/status} body. {@code occurredAt} defaults to now;
 * {@code correction} (default false) allows any status; {@code expectedStatus}, when given, is the
 * status the client last saw and guards against changes made in another tab.
 */
public record StatusChangeRequest(@NotNull ApplicationStatus status, Instant occurredAt, boolean correction,
		ApplicationStatus expectedStatus) {

	/**
	 * JSON entry point: Jackson 3 rejects a missing or null primitive by default
	 * ({@code FAIL_ON_NULL_FOR_PRIMITIVES}), so {@code correction} is read as a {@code Boolean}.
	 */
	@JsonCreator
	StatusChangeRequest(ApplicationStatus status, Instant occurredAt, Boolean correction,
			ApplicationStatus expectedStatus) {
		this(status, occurredAt, Boolean.TRUE.equals(correction), expectedStatus);
	}

}

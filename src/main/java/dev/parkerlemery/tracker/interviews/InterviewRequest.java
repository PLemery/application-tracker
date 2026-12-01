package dev.parkerlemery.tracker.interviews;

import java.time.Instant;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record InterviewRequest(@NotNull Instant scheduledAt, @NotNull InterviewType type,
		@Size(max = 20000) String notes) {
}

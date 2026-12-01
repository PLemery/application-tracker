package dev.parkerlemery.tracker.applications;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

import dev.parkerlemery.tracker.interviews.InterviewRequest;
import dev.parkerlemery.tracker.interviews.InterviewType;

/**
 * The detail page's add-interview form. {@code scheduledAt} is a {@code datetime-local} value
 * ({@code 2026-12-03T14:30}) in the user's timezone. The rules are {@link InterviewRequest}'s.
 */
public class InterviewForm {

	private String scheduledAt;

	private InterviewType type;

	private String notes;

	/** The time as an instant in {@code zone}, or null when blank or not a date and time. */
	Instant scheduledAtIn(ZoneId zone) {
		if (scheduledAt == null || scheduledAt.isBlank()) {
			return null;
		}
		try {
			return LocalDateTime.parse(scheduledAt.strip()).atZone(zone).toInstant();
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	InterviewRequest toRequest(Instant at) {
		return new InterviewRequest(at, type, notes);
	}

	public String getScheduledAt() {
		return scheduledAt;
	}

	public void setScheduledAt(String scheduledAt) {
		this.scheduledAt = scheduledAt;
	}

	public InterviewType getType() {
		return type;
	}

	public void setType(InterviewType type) {
		this.type = type;
	}

	public String getNotes() {
		return notes;
	}

	public void setNotes(String notes) {
		this.notes = notes;
	}

}

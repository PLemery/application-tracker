package dev.parkerlemery.tracker.interviews;

import java.time.Instant;

public record InterviewView(long id, long applicationId, Instant scheduledAt, InterviewType type, String notes) {

	static InterviewView of(Interview interview) {
		return new InterviewView(interview.getId(), interview.getApplicationId(), interview.getScheduledAt(),
				interview.getType(), interview.getNotes());
	}

}

package dev.parkerlemery.tracker.ingest;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.Size;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/**
 * The user's answer to an email waiting for review, also the {@code POST /api/v1/inbox/{id}/accept} body. Exactly
 * one target: an existing {@code applicationId}, or a new application named by {@code newCompanyName} and
 * {@code newTitle}. {@code status} null means link only (for a new application: {@code APPLIED}).
 * {@code trustSender} also remembers the email's sender as a job sender (a {@link SenderRuleAction#TRUST} rule).
 */
public record AcceptCommand(Long applicationId, ApplicationStatus status, @Size(max = 200) String newCompanyName,
		@Size(max = 200) String newTitle, boolean trustSender) {

	/** Without remembering the sender. */
	public AcceptCommand(Long applicationId, ApplicationStatus status, String newCompanyName, String newTitle) {
		this(applicationId, status, newCompanyName, newTitle, false);
	}

	/** The JSON body: a missing or null {@code trustSender} is false. */
	@JsonCreator
	static AcceptCommand fromJson(@JsonProperty("applicationId") Long applicationId,
			@JsonProperty("status") ApplicationStatus status, @JsonProperty("newCompanyName") String newCompanyName,
			@JsonProperty("newTitle") String newTitle, @JsonProperty("trustSender") Boolean trustSender) {
		return new AcceptCommand(applicationId, status, newCompanyName, newTitle, Boolean.TRUE.equals(trustSender));
	}

}

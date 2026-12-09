package dev.parkerlemery.tracker.ingest;

/**
 * Where an ingested email is in its life. {@code AUTO_APPLIED}: automation changed a status or created
 * an application. {@code LINKED}: attached to an application with no change. {@code IGNORED}: confidently
 * not a status email. {@code PENDING_REVIEW} waits for the user, who {@code ACCEPTED} or {@code DISMISSED} it.
 */
public enum InboundEmailState {

	RECEIVED, AUTO_APPLIED, LINKED, IGNORED, PENDING_REVIEW, ACCEPTED, DISMISSED

}

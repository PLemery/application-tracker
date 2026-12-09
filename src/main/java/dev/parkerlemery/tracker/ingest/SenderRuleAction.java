package dev.parkerlemery.tracker.ingest;

/**
 * What to do with a sender's emails. {@code IGNORE}: an email the pipeline can't act on (IGNORE, UNKNOWN or below
 * the threshold) is ignored instead of queued, unless it may be a rejection: a detected rejection at any confidence,
 * or any rejection wording the safety net looks for (even in an UNKNOWN email) still goes to review. {@code TRUST}:
 * the sender counts as a strong job signal, as if it were a job site; it never lowers the 0.9 threshold.
 */
public enum SenderRuleAction {

	IGNORE, TRUST

}

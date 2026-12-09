package dev.parkerlemery.tracker.ingest;

/**
 * What to do with a sender's emails. {@code IGNORE}: an email the pipeline can't act on (IGNORE, UNKNOWN or below
 * the threshold) is ignored instead of queued, unless it may be a rejection. {@code TRUST}: the sender counts as a
 * strong job signal, as if it were a job site.
 */
public enum SenderRuleAction {

	IGNORE, TRUST

}

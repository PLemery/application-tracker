package dev.parkerlemery.tracker.ingest;

/**
 * What a classifier made of an email: the detected status, how sure it is (0 to 1), and the id of the rule
 * that decided ({@code "none"} when nothing matched). The rule id is stored with the email.
 */
public record Classification(DetectedStatus status, double confidence, String rule) {

	public static final Classification NONE = new Classification(DetectedStatus.UNKNOWN, 0.0, "none");

}

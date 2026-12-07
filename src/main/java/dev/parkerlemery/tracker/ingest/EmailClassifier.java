package dev.parkerlemery.tracker.ingest;

/** Reads an email's status. The seam for swapping the rule classifier for another (an LLM, say). */
public interface EmailClassifier {

	Classification classify(EmailMessage email);

}

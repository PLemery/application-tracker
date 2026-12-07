package dev.parkerlemery.tracker.ingest;

/**
 * The company and job title read out of an email, with how sure the extractor is. Either string may be
 * null; {@link #NONE} is what an email with nothing extractable yields.
 */
public record EmailExtraction(String company, String title, double confidence) {

	public static final EmailExtraction NONE = new EmailExtraction(null, null, 0);

}

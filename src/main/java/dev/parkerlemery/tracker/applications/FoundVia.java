package dev.parkerlemery.tracker.applications;

public enum FoundVia {

	LINKEDIN("LinkedIn"), INDEED("Indeed"), COMPANY_SITE("Company site"), REFERRAL("Referral"),
	RECRUITER("Recruiter"), JOB_BOARD("Job board"), OTHER("Other");

	private final String label;

	FoundVia(String label) {
		this.label = label;
	}

	/** Human-readable name for pages. */
	public String label() {
		return label;
	}

}

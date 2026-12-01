package dev.parkerlemery.tracker.applications;

public enum ApplicationStatus {

	SAVED("Saved"), APPLIED("Applied"), OA("OA"), INTERVIEW("Interview"), OFFER("Offer"), REJECTED("Rejected"),
	GHOSTED("Ghosted"), WITHDRAWN("Withdrawn");

	private final String label;

	ApplicationStatus(String label) {
		this.label = label;
	}

	/** Human-readable name for pages. */
	public String label() {
		return label;
	}

}

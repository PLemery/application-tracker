package dev.parkerlemery.tracker.applications;

public enum ApplicationStatus {

	SAVED("Saved"), APPLIED("Applied"), OA("OA"), INTERVIEW("Interview"), OFFER("Offer"), REJECTED("Rejected"),
	GHOSTED("Ghosted"), WITHDRAWN("Withdrawn");

	private final String label;

	ApplicationStatus(String label) {
		this.label = label;
	}

	/** A move that closes the search for this job (Rejected, Ghosted, Withdrawn); pages style it quieter. */
	public boolean closing() {
		return this == REJECTED || this == GHOSTED || this == WITHDRAWN;
	}

	/** The spelled-out name where the label is an abbreviation ("Online assessment" for OA), else the label. */
	public String description() {
		return this == OA ? "Online assessment" : label;
	}

	/** Human-readable name for pages. */
	public String label() {
		return label;
	}

}

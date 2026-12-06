package dev.parkerlemery.tracker.interviews;

public enum InterviewType {

	PHONE_SCREEN("Phone screen"), TECHNICAL("Technical"), BEHAVIORAL("Behavioral"), ONSITE("Onsite"),
	FINAL("Final"), OTHER("Other");

	private final String label;

	InterviewType(String label) {
		this.label = label;
	}

	/** Human-readable name for pages. */
	public String label() {
		return label;
	}

}

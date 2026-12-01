package dev.parkerlemery.tracker.applications;

public enum SalaryPeriod {

	YEAR("per year"), HOUR("per hour");

	private final String label;

	SalaryPeriod(String label) {
		this.label = label;
	}

	/** Human-readable name for pages. */
	public String label() {
		return label;
	}

}

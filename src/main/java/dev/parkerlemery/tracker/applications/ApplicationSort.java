package dev.parkerlemery.tracker.applications;

/** List orderings. Each ends with {@code id DESC} so paging is deterministic. */
public enum ApplicationSort {

	RECENT_ACTIVITY("a.last_status_change_at DESC, a.id DESC"),

	APPLIED_DATE("a.applied_at DESC NULLS LAST, a.id DESC"),

	COMPANY("lower(c.name) ASC, a.created_at DESC, a.id DESC");

	private final String orderBy;

	ApplicationSort(String orderBy) {
		this.orderBy = orderBy;
	}

	/** A fixed SQL fragment, never built from user input. */
	String orderBy() {
		return orderBy;
	}

}

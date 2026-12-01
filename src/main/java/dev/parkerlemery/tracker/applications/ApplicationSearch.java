package dev.parkerlemery.tracker.applications;

import java.util.Set;

/**
 * A list query. Empty {@code statuses} means every status; a blank {@code q} means no text filter;
 * {@code sort} defaults to {@link ApplicationSort#RECENT_ACTIVITY}. A negative page becomes 0 and
 * the size is clamped to 1..{@value #MAX_SIZE}.
 */
public record ApplicationSearch(Set<ApplicationStatus> statuses, String q, ApplicationSort sort, int page,
		int size) {

	public static final int DEFAULT_SIZE = 25;

	public static final int MAX_SIZE = 100;

	public ApplicationSearch {
		statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
		sort = sort == null ? ApplicationSort.RECENT_ACTIVITY : sort;
		page = Math.max(page, 0);
		size = Math.clamp(size, 1, MAX_SIZE);
	}

	boolean hasText() {
		return q != null && !q.isBlank();
	}

}

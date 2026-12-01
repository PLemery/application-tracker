package dev.parkerlemery.tracker.applications;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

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
		// A blank form value ("?status=") binds as a null element; it means no filter, not an error.
		statuses = statuses == null ? Set.of()
				: statuses.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
		sort = sort == null ? ApplicationSort.RECENT_ACTIVITY : sort;
		page = Math.max(page, 0);
		size = Math.clamp(size, 1, MAX_SIZE);
	}

	boolean hasText() {
		return q != null && !q.isBlank();
	}

}

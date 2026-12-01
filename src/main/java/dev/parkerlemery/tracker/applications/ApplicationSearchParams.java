package dev.parkerlemery.tracker.applications;

import java.util.Set;

/**
 * The list query parameters shared by {@code GET /api/v1/applications} and the {@code /applications}
 * page: {@code status} (repeatable), {@code q}, {@code sort}, {@code page} and {@code size}. Bound as
 * a model attribute, so an unknown status or sort is a binding error (400).
 */
public record ApplicationSearchParams(Set<ApplicationStatus> status, String q, ApplicationSort sort, Integer page,
		Integer size) {

	public ApplicationSearch toSearch() {
		return new ApplicationSearch(status, q, sort, page == null ? 0 : page,
				size == null ? ApplicationSearch.DEFAULT_SIZE : size);
	}

}

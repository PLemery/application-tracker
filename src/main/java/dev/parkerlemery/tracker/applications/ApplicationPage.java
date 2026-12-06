package dev.parkerlemery.tracker.applications;

import java.util.List;

/** One page of {@link ApplicationSummary}s; {@code total} counts every match across all pages. */
public record ApplicationPage(List<ApplicationSummary> items, int page, int size, long total) {
}

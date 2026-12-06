package dev.parkerlemery.tracker.stats;

import java.util.Map;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/**
 * How many applications reached each stage (from effective history), plus the current count per
 * status with every status present.
 */
public record FunnelStats(long applied, long oa, long interview, long offer,
		Map<ApplicationStatus, Long> currentByStatus) {
}

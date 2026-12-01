package dev.parkerlemery.tracker.stats;

/**
 * Applied and callback (reached OA) counts for one resume; {@code resumeId} is null and the label
 * is {@value StatsRepository#NO_RESUME} for applications sent without one.
 */
public record ResumePerformance(Long resumeId, String label, long applied, long callbacks, double callbackRate) {
}

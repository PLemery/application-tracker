package dev.parkerlemery.tracker.stats;

/**
 * Days from applying to the first response, rounded to one decimal; the averages are null when
 * nothing has had a response yet. {@code awaiting} counts applications currently APPLIED.
 */
public record ResponseTimeStats(long responded, long awaiting, Double averageDays, Double medianDays) {
}

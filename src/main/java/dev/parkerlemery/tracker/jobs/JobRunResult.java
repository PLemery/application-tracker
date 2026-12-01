package dev.parkerlemery.tracker.jobs;

/** The outcome of a successful job run, returned by {@code POST /internal/jobs/{name}}. */
public record JobRunResult(String job, String status, int itemsProcessed, long durationMs) {
}

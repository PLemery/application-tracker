package dev.parkerlemery.tracker.stats;

import java.time.LocalDate;

/** Applications applied and first responses received in the week starting Monday {@code weekStart}. */
public record WeeklyActivity(LocalDate weekStart, long applied, long responses) {
}

package dev.parkerlemery.tracker.applications;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

import dev.parkerlemery.tracker.common.BadRequestException;

/**
 * Turns a date picked on a page ("status date", ISO {@code yyyy-MM-dd}) into the instant stored for
 * a status change, in the user's timezone: blank or today means now (so today's change sorts after
 * earlier ones today), a past date means 12:00 local on that day, and a future date is rejected.
 */
public final class StatusDates {

	public static final String FUTURE_DATE = "Can't be in the future";

	public static final String INVALID_DATE = "Enter a date like 2026-10-01";

	private static final LocalTime PAST_DAY_TIME = LocalTime.NOON;

	private StatusDates() {
	}

	/** @throws BadRequestException for a future or unparseable date, with a message fit for a field error */
	public static Instant toInstant(String isoDate, ZoneId zone, Clock clock) {
		Instant now = clock.instant();
		if (isoDate == null || isoDate.isBlank()) {
			return now;
		}
		LocalDate date;
		try {
			date = LocalDate.parse(isoDate.strip());
		}
		catch (DateTimeParseException ex) {
			throw new BadRequestException(INVALID_DATE);
		}
		LocalDate today = LocalDate.ofInstant(now, zone);
		if (date.isAfter(today)) {
			throw new BadRequestException(FUTURE_DATE);
		}
		return date.isEqual(today) ? now : date.atTime(PAST_DAY_TIME).atZone(zone).toInstant();
	}

}

package dev.parkerlemery.tracker.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * Date display for pages, in the viewer's timezone. Templates call it as
 * {@code ${@dateFormats.relative(instant, userZone)}}. A null instant formats as "".
 */
@Component("dateFormats")
public class DateFormats {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a", Locale.US);

	private final Clock clock;

	public DateFormats(Clock clock) {
		this.clock = clock;
	}

	/** "today", "yesterday" or "N days ago", counted in calendar days in {@code zone}. */
	public String relative(Instant instant, ZoneId zone) {
		if (instant == null) {
			return "";
		}
		LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
		long days = ChronoUnit.DAYS.between(LocalDate.ofInstant(instant, zone), today);
		if (days <= 0) {
			return "today";
		}
		return days == 1 ? "yesterday" : days + " days ago";
	}

	/** For example "Dec 1, 2026". */
	public String date(Instant instant, ZoneId zone) {
		return instant == null ? "" : DATE.format(instant.atZone(zone));
	}

	/** For example "Dec 3, 2026, 2:30 PM". */
	public String dateTime(Instant instant, ZoneId zone) {
		return instant == null ? "" : DATE_TIME.format(instant.atZone(zone));
	}

}

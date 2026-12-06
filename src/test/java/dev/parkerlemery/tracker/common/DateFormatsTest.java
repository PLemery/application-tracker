package dev.parkerlemery.tracker.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class DateFormatsTest {

	static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	/** 10:00 on Tue 1 Dec 2026 in New York. */
	static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

	final DateFormats formats = new DateFormats(Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void sameLocalDayIsToday() {
		assertThat(formats.relative(NOW, NEW_YORK)).isEqualTo("today");
		// 00:30 New York, the first minutes of the same local day.
		assertThat(formats.relative(Instant.parse("2026-12-01T05:30:00Z"), NEW_YORK)).isEqualTo("today");
	}

	@Test
	void previousLocalDayIsYesterdayEvenOnTheSameUtcDay() {
		// 23:30 on 30 Nov in New York, but already 1 Dec in UTC.
		Instant lateLastNight = Instant.parse("2026-12-01T04:30:00Z");
		assertThat(formats.relative(lateLastNight, NEW_YORK)).isEqualTo("yesterday");
		assertThat(formats.relative(lateLastNight, ZoneOffset.UTC)).isEqualTo("today");
	}

	@Test
	void olderDaysCountCalendarDays() {
		assertThat(formats.relative(Instant.parse("2026-11-29T05:00:00Z"), NEW_YORK)).isEqualTo("2 days ago");
		assertThat(formats.relative(Instant.parse("2026-11-28T15:00:00Z"), NEW_YORK)).isEqualTo("3 days ago");
		assertThat(formats.relative(Instant.parse("2026-10-02T15:00:00Z"), NEW_YORK)).isEqualTo("60 days ago");
	}

	@Test
	void futureInstantIsToday() {
		assertThat(formats.relative(NOW.plusSeconds(3 * 86_400), NEW_YORK)).isEqualTo("today");
	}

	@Test
	void dateUsesTheGivenZone() {
		assertThat(formats.date(NOW, NEW_YORK)).isEqualTo("Dec 1, 2026");
		assertThat(formats.date(Instant.parse("2026-12-01T04:30:00Z"), NEW_YORK)).isEqualTo("Nov 30, 2026");
	}

	@Test
	void dateTimeUsesTheGivenZone() {
		assertThat(formats.dateTime(Instant.parse("2026-12-03T19:30:00Z"), NEW_YORK)).isEqualTo("Dec 3, 2026, 2:30 PM");
		assertThat(formats.dateTime(null, NEW_YORK)).isEmpty();
	}

	@Test
	void nullIsBlank() {
		assertThat(formats.relative(null, NEW_YORK)).isEmpty();
		assertThat(formats.date(null, NEW_YORK)).isEmpty();
	}

}

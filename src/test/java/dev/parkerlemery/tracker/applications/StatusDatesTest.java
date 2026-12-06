package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import dev.parkerlemery.tracker.common.BadRequestException;

class StatusDatesTest {

	static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	/** 23:30 on Tue 1 Dec 2026 in New York, when it is already 2 Dec in UTC. */
	static final Instant LATE_EVENING = Instant.parse("2026-12-02T04:30:00Z");

	final Clock clock = Clock.fixed(LATE_EVENING, ZoneOffset.UTC);

	@Test
	void blankIsNow() {
		assertThat(StatusDates.toInstant(null, NEW_YORK, clock)).isEqualTo(LATE_EVENING);
		assertThat(StatusDates.toInstant("", NEW_YORK, clock)).isEqualTo(LATE_EVENING);
		assertThat(StatusDates.toInstant("  ", NEW_YORK, clock)).isEqualTo(LATE_EVENING);
	}

	@Test
	void todayInTheUsersZoneIsNowEvenWhenUtcIsAlreadyTomorrow() {
		assertThat(StatusDates.toInstant("2026-12-01", NEW_YORK, clock)).isEqualTo(LATE_EVENING);
	}

	@Test
	void tomorrowInTheUsersZoneIsFutureEvenWhenItIsTodayInUtc() {
		assertThatThrownBy(() -> StatusDates.toInstant("2026-12-02", NEW_YORK, clock))
			.isInstanceOf(BadRequestException.class)
			.hasMessage("Can't be in the future");
		// The same date is "today" for a UTC user.
		assertThat(StatusDates.toInstant("2026-12-02", ZoneOffset.UTC, clock)).isEqualTo(LATE_EVENING);
	}

	@Test
	void pastDateIsNoonLocal() {
		// Yesterday in New York (EST, UTC-5).
		assertThat(StatusDates.toInstant("2026-11-30", NEW_YORK, clock))
			.isEqualTo(Instant.parse("2026-11-30T17:00:00Z"));
		// During daylight saving time (EDT, UTC-4).
		assertThat(StatusDates.toInstant("2026-10-01", NEW_YORK, clock))
			.isEqualTo(Instant.parse("2026-10-01T16:00:00Z"));
		// A DST change day still gets 12:00 local.
		assertThat(StatusDates.toInstant("2026-03-08", NEW_YORK, clock))
			.isEqualTo(Instant.parse("2026-03-08T16:00:00Z"));
	}

	@Test
	void surroundingWhitespaceIsIgnored() {
		assertThat(StatusDates.toInstant(" 2026-10-01 ", NEW_YORK, clock))
			.isEqualTo(Instant.parse("2026-10-01T16:00:00Z"));
	}

	@Test
	void unparseableDateIsAFriendlyBadRequest() {
		for (String bad : new String[] { "yesterday", "10/01/2026", "2026-13-01", "2026-02-30" }) {
			assertThatThrownBy(() -> StatusDates.toInstant(bad, NEW_YORK, clock))
				.isInstanceOf(BadRequestException.class)
				.hasMessage(StatusDates.INVALID_DATE);
		}
	}

}

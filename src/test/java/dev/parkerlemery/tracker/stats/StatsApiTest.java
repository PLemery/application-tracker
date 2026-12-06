package dev.parkerlemery.tracker.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.applications.ApplicationStatus;
import dev.parkerlemery.tracker.applications.CreateApplicationCommand;
import dev.parkerlemery.tracker.applications.JobApplicationService;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class StatsApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	JobApplicationService applications;

	@Autowired
	Clock clock;

	@ParameterizedTest
	@ValueSource(strings = { "0", "53", "abc" })
	void weeksOutOfRangeIs400(String weeks) {
		TestUser u = testUsers.create();
		assertThat(mvc.get().uri("/api/v1/stats/weekly?weeks={w}", weeks).with(apiAuth.bearer(u)).exchange())
			.hasStatus(HttpStatus.BAD_REQUEST)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
			.bodyJson()
			.extractingPath("$.status")
			.isEqualTo(400);
	}

	@Test
	void endpointsReturnJson() {
		TestUser u = testUsers.create("America/New_York");
		applications.create(u.id(), new CreateApplicationCommand("Stripe", "Backend Engineer", null, null, null, null,
				null, null, null, null, null, null, ApplicationStatus.APPLIED, null));

		assertThat(mvc.get().uri("/api/v1/stats/funnel").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.hasContentType(MediaType.APPLICATION_JSON)
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.applied").isEqualTo(1);
				assertThat(json).extractingPath("$.oa").isEqualTo(0);
				assertThat(json).extractingPath("$.interview").isEqualTo(0);
				assertThat(json).extractingPath("$.offer").isEqualTo(0);
				assertThat(json).extractingPath("$.currentByStatus.APPLIED").isEqualTo(1);
				assertThat(json).extractingPath("$.currentByStatus.WITHDRAWN").isEqualTo(0);
			});

		assertThat(mvc.get().uri("/api/v1/stats/resume-performance").with(apiAuth.bearer(u)).exchange())
			.hasStatusOk()
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.length()").isEqualTo(1);
				assertThat(json).extractingPath("$[0].resumeId").isNull();
				assertThat(json).extractingPath("$[0].label").isEqualTo("No resume");
				assertThat(json).extractingPath("$[0].applied").isEqualTo(1);
				assertThat(json).extractingPath("$[0].callbacks").isEqualTo(0);
				assertThat(json).extractingPath("$[0].callbackRate").isEqualTo(0.0);
			});

		assertThat(mvc.get().uri("/api/v1/stats/response-time").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.responded").isEqualTo(0);
				assertThat(json).extractingPath("$.awaiting").isEqualTo(1);
				assertThat(json).extractingPath("$.averageDays").isNull();
				assertThat(json).extractingPath("$.medianDays").isNull();
			});

		LocalDate thisWeek = LocalDate.ofInstant(clock.instant(), ZoneId.of("America/New_York"))
			.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		assertThat(mvc.get().uri("/api/v1/stats/weekly").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.length()").isEqualTo(12);
				assertThat(json).extractingPath("$[0].weekStart").isEqualTo(thisWeek.minusWeeks(11).toString());
				assertThat(json).extractingPath("$[11].weekStart").isEqualTo(thisWeek.toString());
				assertThat(json).extractingPath("$[11].applied").isEqualTo(1);
				assertThat(json).extractingPath("$[11].responses").isEqualTo(0);
			});

		assertThat(mvc.get().uri("/api/v1/stats/weekly?weeks=1").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(1);
		assertThat(mvc.get().uri("/api/v1/stats/weekly?weeks=52").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(52);
	}

	@Test
	void requiresAuthentication() {
		assertThat(mvc.get().uri("/api/v1/stats/funnel").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
	}

}

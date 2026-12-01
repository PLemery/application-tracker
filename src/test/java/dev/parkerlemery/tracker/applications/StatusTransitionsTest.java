package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StatusTransitionsTest {

	@ParameterizedTest
	@CsvSource({ "SAVED,APPLIED,true", "SAVED,OA,false", "APPLIED,GHOSTED,true", "GHOSTED,INTERVIEW,true",
			"GHOSTED,APPLIED,false", "OFFER,WITHDRAWN,true", "REJECTED,APPLIED,false", "WITHDRAWN,SAVED,false",
			"OA,OA,false" })
	void matchesReadmeTable(ApplicationStatus from, ApplicationStatus to, boolean allowed) {
		assertThat(StatusTransitions.isAllowed(from, to)).isEqualTo(allowed);
		assertThat(StatusTransitions.allowedFrom(from).contains(to)).isEqualTo(allowed);
	}

	@Test
	void fullTableMatchesReadme() {
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.SAVED))
			.containsExactlyInAnyOrder(ApplicationStatus.APPLIED, ApplicationStatus.WITHDRAWN);
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.APPLIED)).containsExactlyInAnyOrder(
				ApplicationStatus.OA, ApplicationStatus.INTERVIEW, ApplicationStatus.OFFER,
				ApplicationStatus.REJECTED, ApplicationStatus.GHOSTED, ApplicationStatus.WITHDRAWN);
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.OA)).containsExactlyInAnyOrder(
				ApplicationStatus.INTERVIEW, ApplicationStatus.REJECTED, ApplicationStatus.GHOSTED,
				ApplicationStatus.WITHDRAWN);
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.INTERVIEW)).containsExactlyInAnyOrder(
				ApplicationStatus.OFFER, ApplicationStatus.REJECTED, ApplicationStatus.GHOSTED,
				ApplicationStatus.WITHDRAWN);
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.GHOSTED)).containsExactlyInAnyOrder(
				ApplicationStatus.OA, ApplicationStatus.INTERVIEW, ApplicationStatus.OFFER,
				ApplicationStatus.REJECTED);
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.OFFER))
			.containsExactly(ApplicationStatus.WITHDRAWN);
	}

	@Test
	void terminalStatusesHaveNoMoves() {
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.REJECTED)).isEmpty();
		assertThat(StatusTransitions.allowedFrom(ApplicationStatus.WITHDRAWN)).isEmpty();
		for (ApplicationStatus to : EnumSet.allOf(ApplicationStatus.class)) {
			assertThat(StatusTransitions.isAllowed(ApplicationStatus.REJECTED, to)).isFalse();
			assertThat(StatusTransitions.isAllowed(ApplicationStatus.WITHDRAWN, to)).isFalse();
		}
	}

}

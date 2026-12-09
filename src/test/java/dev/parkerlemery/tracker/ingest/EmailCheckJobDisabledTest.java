package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.parkerlemery.tracker.IntegrationTest;

/** The plain test context leaves mail off (the default). */
@IntegrationTest
class EmailCheckJobDisabledTest {

	@Autowired
	EmailCheckJob job;

	@Test
	void disabledMailReturnsZero() {
		assertThat(job.name()).isEqualTo("email-check");
		assertThat(job.run()).isZero();
	}

}

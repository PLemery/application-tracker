package dev.parkerlemery.tracker.jobs;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

class LocalJobSchedulerTest {

	@Test
	void runsEmailCheckAndSwallowsAlreadyRunning() {
		JobRunner runner = mock(JobRunner.class);
		when(runner.run("email-check")).thenThrow(new JobAlreadyRunningException("email-check"));
		LocalJobScheduler scheduler = new LocalJobScheduler(runner);

		assertThatCode(scheduler::checkEmail).doesNotThrowAnyException();
		verify(runner).run("email-check");
	}

}

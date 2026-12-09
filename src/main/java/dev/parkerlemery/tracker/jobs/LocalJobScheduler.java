package dev.parkerlemery.tracker.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * For running the app locally with the {@code local-jobs} profile: checks mail every 30 minutes (first after
 * one minute). Production has no in-process scheduler; GitHub Actions triggers the jobs over HTTP.
 */
@Component
@Profile("local-jobs")
@EnableScheduling
class LocalJobScheduler {

	private static final Logger log = LoggerFactory.getLogger(LocalJobScheduler.class);

	private final JobRunner runner;

	LocalJobScheduler(JobRunner runner) {
		this.runner = runner;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT30M")
	void checkEmail() {
		try {
			runner.run("email-check");
		}
		catch (JobAlreadyRunningException ex) {
			log.info("Skipping scheduled email-check: a run is already in progress");
		}
	}

}

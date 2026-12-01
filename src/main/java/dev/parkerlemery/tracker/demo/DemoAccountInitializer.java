package dev.parkerlemery.tracker.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.parkerlemery.tracker.common.AppProperties;

/**
 * Seeds the demo account on startup when the demo is on and the account doesn't exist yet, so a
 * fresh deploy has it before the first nightly reset. Never fails startup: if two instances race,
 * the loser's insert hits the unique email index and its transaction rolls back; that is logged.
 */
@Component
class DemoAccountInitializer implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DemoAccountInitializer.class);

	private final DemoDataService demoData;

	private final AppProperties properties;

	DemoAccountInitializer(DemoDataService demoData, AppProperties properties) {
		this.demoData = demoData;
		this.properties = properties;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (!properties.demo().enabled() || demoData.demoUserExists()) {
			return;
		}
		try {
			int created = demoData.reset();
			log.info("Seeded the demo account with {} applications", created);
		}
		catch (RuntimeException ex) {
			log.warn("Could not seed the demo account at startup (another instance may have done it): {}",
					ex.toString());
		}
	}

}

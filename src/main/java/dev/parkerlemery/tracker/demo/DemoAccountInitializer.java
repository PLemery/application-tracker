package dev.parkerlemery.tracker.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.parkerlemery.tracker.common.AppProperties;

/**
 * When the demo is on: seeds the demo account on startup if it doesn't exist yet, so a fresh
 * deploy has it before the first scheduled reset; otherwise syncs its password with the configured
 * one, so rotating {@code APP_DEMO_PASSWORD} works as soon as the redeploy starts. Never fails
 * startup: any failure (for example losing a race with another instance on the unique email index)
 * rolls back and is logged.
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
		if (!properties.demo().enabled()) {
			return;
		}
		try {
			if (demoData.demoUserExists()) {
				if (demoData.syncPassword()) {
					log.info("Updated the demo account's password to the configured one");
				}
				return;
			}
			int created = demoData.reset();
			log.info("Seeded the demo account with {} applications", created);
		}
		catch (RuntimeException ex) {
			log.warn("Demo account setup failed", ex);
		}
	}

}

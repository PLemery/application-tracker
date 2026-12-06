package dev.parkerlemery.tracker.demo;

import org.springframework.stereotype.Component;

import dev.parkerlemery.tracker.common.AppProperties;
import dev.parkerlemery.tracker.jobs.TriggeredJob;

/** Nightly wipe and re-seed of the public demo account; a no-op when the demo is off. */
@Component
class DemoResetJob implements TriggeredJob {

	private final DemoDataService demoData;

	private final AppProperties properties;

	DemoResetJob(DemoDataService demoData, AppProperties properties) {
		this.demoData = demoData;
		this.properties = properties;
	}

	@Override
	public String name() {
		return "demo-reset";
	}

	@Override
	public int run() {
		return properties.demo().enabled() ? demoData.reset() : 0;
	}

}

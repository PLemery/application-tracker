package dev.parkerlemery.tracker;

import org.springframework.boot.SpringApplication;

public class TestApplicationTrackerApplication {

	public static void main(String[] args) {
		SpringApplication.from(ApplicationTrackerApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}

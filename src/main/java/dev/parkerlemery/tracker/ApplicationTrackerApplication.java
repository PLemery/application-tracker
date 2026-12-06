package dev.parkerlemery.tracker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ApplicationTrackerApplication {

	public static void main(String[] args) {
		SpringApplication.run(ApplicationTrackerApplication.class, args);
	}

}

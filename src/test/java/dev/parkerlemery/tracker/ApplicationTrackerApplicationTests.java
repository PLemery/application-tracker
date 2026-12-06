package dev.parkerlemery.tracker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@IntegrationTest
class ApplicationTrackerApplicationTests {

	@Autowired
	MockMvcTester mvc;

	@Test
	void contextLoads() {
	}

	@Test
	void healthIsUpAndPublic() {
		assertThat(mvc.get().uri("/actuator/health")).hasStatusOk()
			.bodyJson().extractingPath("$.status").isEqualTo("UP");
	}

}

package dev.parkerlemery.tracker;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import dev.parkerlemery.tracker.support.TestUsers;

/**
 * The prod forwarded-header setup on a real Tomcat: {@code web-server} strategy (Tomcat's
 * RemoteIpValve, Boot defaults). Requests come from 127.0.0.1, which is in the default internal-proxy
 * ranges like Render's proxy, so the valve applies. {@code ProdProfileStartupTest} pins that prod
 * uses this strategy. Its own context (and container), because MockMvc bypasses Tomcat's valves.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = "server.request.header.forwarded.strategy=web-server")
@Import({ TestcontainersConfiguration.class, TestUsers.class })
@ActiveProfiles("test")
class ForwardedHeadersTest {

	/** What Render's proxy appends: the address the connection really came from. */
	private static final String ATTACKER_IP = "198.51.100.7";

	@LocalServerPort
	int port;

	@Autowired
	TestUsers testUsers;

	private final HttpClient http = HttpClient.newHttpClient();

	private int apiLogin(String email, String password, String forwardedFor) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
			.header("Content-Type", "application/json")
			.header("X-Forwarded-For", forwardedFor)
			.POST(HttpRequest.BodyPublishers
				.ofString("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
			.build();
		return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	@Test
	void spoofedLeftMostForwardedForEntriesDoNotDodgeTheLockout() throws Exception {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			// A fresh made-up address each time in the client-controlled part of the header.
			assertThat(apiLogin(user.email(), "wrong-password", "203.0.113." + i + ", " + ATTACKER_IP))
				.isEqualTo(401);
		}

		assertThat(apiLogin(user.email(), user.password(), "203.0.113.99, " + ATTACKER_IP)).as("same real client")
			.isEqualTo(429);
		assertThat(apiLogin(user.email(), user.password(), ATTACKER_IP + ", 198.51.100.8")).as("another real client")
			.isEqualTo(200);
	}

	/**
	 * Spring Security writes HSTS only on secure requests, so the header shows whether the request
	 * counts as HTTPS. (Redirects are relative, so the browser keeps its https scheme either way.)
	 */
	@Test
	void forwardedProtoHttpsMakesTheRequestSecure() throws Exception {
		HttpResponse<Void> viaProxy = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/login"))
			.header("X-Forwarded-Proto", "https")
			.build(), HttpResponse.BodyHandlers.discarding());
		HttpResponse<Void> plain = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/login"))
			.build(), HttpResponse.BodyHandlers.discarding());

		assertThat(viaProxy.statusCode()).isEqualTo(200);
		assertThat(viaProxy.headers().firstValue("Strict-Transport-Security")).isPresent();
		assertThat(plain.headers().firstValue("Strict-Transport-Security")).isEmpty();
	}

}

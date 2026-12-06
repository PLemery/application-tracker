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
 * RemoteIpValve) reading the client IP from {@code CF-Connecting-IP}. On Render, Cloudflare sits in
 * front of the app: it appends its own (changing, public) edge IP to X-Forwarded-For, so the
 * right-most untrusted XFF hop is a Cloudflare address, not the client; and it always sets
 * CF-Connecting-IP to the real client IP (requests that try to send it themselves are rejected at
 * the edge with error 1000). Requests here come from 127.0.0.1, which is in the default
 * internal-proxy ranges like Render's 10.x proxy, so the valve applies. {@code ProdProfileStartupTest}
 * pins the prod settings. Its own context (and container), because MockMvc bypasses Tomcat's valves.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "server.request.header.forwarded.strategy=web-server",
				"server.tomcat.remoteip.remote-ip-header=CF-Connecting-IP" })
@Import({ TestcontainersConfiguration.class, TestUsers.class })
@ActiveProfiles("test")
class ForwardedHeadersTest {

	/** The real client, as Cloudflare reports it in CF-Connecting-IP. */
	private static final String CLIENT_IP = "198.51.100.7";

	@LocalServerPort
	int port;

	@Autowired
	TestUsers testUsers;

	private final HttpClient http = HttpClient.newHttpClient();

	/** A login as it arrives through Render: Cloudflare's headers plus a client-controlled XFF prefix. */
	private int apiLogin(String email, String password, String connectingIp, String forwardedFor) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
			.header("Content-Type", "application/json")
			.header("CF-Connecting-IP", connectingIp)
			.header("X-Forwarded-For", forwardedFor)
			.POST(HttpRequest.BodyPublishers
				.ofString("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
			.build();
		return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	@Test
	void lockoutKeysOnTheCloudflareClientIpNotTheForwardedForChain() throws Exception {
		TestUsers.TestUser user = testUsers.create();
		for (int i = 0; i < 5; i++) {
			// A made-up client-supplied hop, then the real client, then a different Cloudflare edge each time.
			String forwardedFor = "203.0.113." + i + ", " + CLIENT_IP + ", 104.16.0." + i;
			assertThat(apiLogin(user.email(), "wrong-password", CLIENT_IP, forwardedFor)).isEqualTo(401);
		}

		assertThat(apiLogin(user.email(), user.password(), CLIENT_IP, "203.0.113.99, " + CLIENT_IP + ", 104.16.0.99"))
			.as("same real client")
			.isEqualTo(429);
		assertThat(apiLogin(user.email(), user.password(), "198.51.100.8", "198.51.100.8, 104.16.0.1"))
			.as("another real client")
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

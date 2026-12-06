package dev.parkerlemery.tracker.applications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationListApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	JobApplicationService applications;

	private long create(TestUser u, String company, String title, ApplicationStatus status) {
		var cmd = new CreateApplicationCommand(company, title, null, null, null, null, null, null, null, null, null,
				null, status, null);
		return applications.create(u.id(), cmd).id();
	}

	@Test
	void listsFiltersAndSearches() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		long stripe = create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		long plaid = create(u, "Plaid", "Frontend Engineer", ApplicationStatus.OA);
		create(u, "Ramp", "Designer", ApplicationStatus.SAVED);
		create(other, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);

		assertThat(mvc.get()
			.uri("/api/v1/applications?status=APPLIED&status=OA&sort=COMPANY")
			.with(apiAuth.bearer(u))
			.exchange()).hasStatusOk()
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.items[*].id")
					.asArray()
					.containsExactly((int) plaid, (int) stripe);
				assertThat(json).extractingPath("$.total").isEqualTo(2);
				assertThat(json).extractingPath("$.page").isEqualTo(0);
				assertThat(json).extractingPath("$.size").isEqualTo(25);
				assertThat(json).extractingPath("$.items[0].companyName").isEqualTo("Plaid");
			});

		assertThat(mvc.get().uri("/api/v1/applications?q=strip").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.extractingPath("$.items[*].id")
			.asArray()
			.containsExactly((int) stripe);

		assertThat(mvc.get().uri("/api/v1/applications?q=").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.extractingPath("$.total")
			.isEqualTo(3);
	}

	@Test
	void blankStatusValuesAreIgnored() {
		TestUser u = testUsers.create();
		long applied = create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);
		create(u, "Plaid", "Designer", ApplicationStatus.SAVED);

		for (String query : new String[] { "status=APPLIED&status=", "status=APPLIED,", "status=" }) {
			var result = mvc.get().uri("/api/v1/applications?" + query).with(apiAuth.bearer(u)).exchange();
			if (query.equals("status=")) {
				assertThat(result).hasStatusOk().bodyJson().extractingPath("$.total").isEqualTo(2);
			}
			else {
				assertThat(result).hasStatusOk()
					.bodyJson()
					.extractingPath("$.items[*].id")
					.asArray()
					.containsExactly((int) applied);
			}
		}
	}

	@Test
	void clampsPageAndSize() {
		TestUser u = testUsers.create();
		create(u, "Stripe", "Backend Engineer", ApplicationStatus.APPLIED);

		assertThat(mvc.get().uri("/api/v1/applications?size=1000&page=-2").with(apiAuth.bearer(u)).exchange())
			.hasStatusOk()
			.bodyJson()
			.satisfies(json -> {
				assertThat(json).extractingPath("$.size").isEqualTo(100);
				assertThat(json).extractingPath("$.page").isEqualTo(0);
				assertThat(json).extractingPath("$.total").isEqualTo(1);
			});
		assertThat(mvc.get().uri("/api/v1/applications?size=0").with(apiAuth.bearer(u)).exchange()).hasStatusOk()
			.bodyJson()
			.extractingPath("$.size")
			.isEqualTo(1);
	}

	@Test
	void invalidEnumValuesAreBadRequestWithoutInternals() throws Exception {
		TestUser u = testUsers.create();

		for (String param : new String[] { "sort=NEWEST", "status=HIRED", "status=APPLIED&status=HIRED" }) {
			String field = param.startsWith("sort") ? "sort" : "status";
			var result = mvc.get().uri("/api/v1/applications?" + param).with(apiAuth.bearer(u)).exchange();
			assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).bodyJson().satisfies(json -> {
				assertThat(json).extractingPath("$.status").isEqualTo(400);
				assertThat(json).extractingPath("$.errors[0].field").isEqualTo(field);
				assertThat(json).extractingPath("$.errors[0].message").isEqualTo("Invalid value.");
			});
			assertThat(result.getResponse().getContentAsString()).doesNotContain("java.")
				.doesNotContain("Failed to convert")
				.doesNotContain("dev.parkerlemery");
		}
	}

	@Test
	void requiresAuthentication() {
		assertThat(mvc.get().uri("/api/v1/applications").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
	}

}

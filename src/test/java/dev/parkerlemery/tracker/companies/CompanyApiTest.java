package dev.parkerlemery.tracker.companies;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.support.ApiAuth;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class CompanyApiTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TestUsers testUsers;

	@Autowired
	ApiAuth apiAuth;

	@Autowired
	CompanyService companies;

	@Autowired
	JdbcClient jdbc;

	private static final String CONTACT_JSON = """
			{"name":"Ada Lovelace","email":"ada@stripe.com","role":"Recruiter",
			 "linkedinUrl":"https://www.linkedin.com/in/ada"}
			""";

	private MvcTestResult send(String method, String uri, TestUser user, String json) {
		var request = switch (method) {
			case "POST" -> mvc.post().uri(uri);
			case "PUT" -> mvc.put().uri(uri);
			default -> throw new IllegalArgumentException(method);
		};
		return request.with(apiAuth.bearer(user)).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
	}

	private long createContact(TestUser user, long companyId) throws Exception {
		MvcTestResult created = send("POST", "/api/v1/companies/" + companyId + "/contacts", user, CONTACT_JSON);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private long contactCount(long companyId) {
		return jdbc.sql("SELECT count(*) FROM contacts WHERE company_id = ?").param(companyId)
			.query(Long.class)
			.single();
	}

	@Test
	void companyListGetAndUpdate() {
		TestUser u = testUsers.create();
		long id = companies.findOrCreate(u.id(), "Stripe").getId();

		MvcTestResult list = mvc.get().uri("/api/v1/companies").with(apiAuth.bearer(u)).exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$[0].name").isEqualTo("Stripe");
		assertThat(list).bodyJson().extractingPath("$[0].applicationCount").isEqualTo(0);

		MvcTestResult updated = send("PUT", "/api/v1/companies/" + id, u,
				"{\"name\":\"Stripe, Inc.\",\"domain\":\"stripe.com\",\"website\":\"https://stripe.com\"}");
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.name").isEqualTo("Stripe, Inc.");

		MvcTestResult got = mvc.get().uri("/api/v1/companies/" + id).with(apiAuth.bearer(u)).exchange();
		assertThat(got).hasStatusOk();
		assertThat(got).bodyJson().extractingPath("$.website").isEqualTo("https://stripe.com");
		assertThat(got).bodyJson().extractingPath("$.domain").isEqualTo("stripe.com");
	}

	@Test
	void renameToExistingNameIs409() {
		TestUser u = testUsers.create();
		companies.findOrCreate(u.id(), "Stripe");
		long acme = companies.findOrCreate(u.id(), "Acme").getId();
		MvcTestResult result = send("PUT", "/api/v1/companies/" + acme, u, "{\"name\":\"stripe\"}");
		assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("A company named stripe already exists");
	}

	@Test
	void nonHttpWebsiteIs400WithFieldError() {
		TestUser u = testUsers.create();
		long id = companies.findOrCreate(u.id(), "Stripe").getId();
		MvcTestResult result = send("PUT", "/api/v1/companies/" + id, u,
				"{\"name\":\"Stripe\",\"website\":\"javascript:alert(1)\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("website");
	}

	@Test
	void contactCrudRoundTrip() throws Exception {
		TestUser u = testUsers.create();
		long companyId = companies.findOrCreate(u.id(), "Stripe").getId();

		MvcTestResult created = send("POST", "/api/v1/companies/" + companyId + "/contacts", u, CONTACT_JSON);
		assertThat(created).hasStatus(HttpStatus.CREATED);
		assertThat(created).bodyJson().extractingPath("$.companyId").isEqualTo((int) companyId);
		assertThat(created).bodyJson().extractingPath("$.name").isEqualTo("Ada Lovelace");
		assertThat(created).bodyJson().extractingPath("$.email").isEqualTo("ada@stripe.com");
		assertThat(created).bodyJson().extractingPath("$.role").isEqualTo("Recruiter");
		assertThat(created).bodyJson().extractingPath("$.linkedinUrl").isEqualTo("https://www.linkedin.com/in/ada");
		long contactId = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();

		MvcTestResult list = mvc.get().uri("/api/v1/companies/" + companyId + "/contacts").with(apiAuth.bearer(u))
			.exchange();
		assertThat(list).hasStatusOk();
		assertThat(list).bodyJson().extractingPath("$[*].id").asArray().containsExactly((int) contactId);

		MvcTestResult updated = send("PUT", "/api/v1/contacts/" + contactId, u,
				"{\"name\":\"Ada King\",\"email\":null,\"role\":\"Hiring manager\"}");
		assertThat(updated).hasStatusOk();
		assertThat(updated).bodyJson().extractingPath("$.name").isEqualTo("Ada King");
		assertThat(updated).bodyJson().extractingPath("$.email").isNull();
		assertThat(updated).bodyJson().extractingPath("$.role").isEqualTo("Hiring manager");
		assertThat(updated).bodyJson().extractingPath("$.linkedinUrl").isNull();

		assertThat(mvc.delete().uri("/api/v1/contacts/" + contactId).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(contactCount(companyId)).isZero();
		assertThat(mvc.delete().uri("/api/v1/contacts/" + contactId).with(apiAuth.bearer(u)))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	void otherUsersCompanyIs404ForGetPutAndContactList() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long companyId = companies.findOrCreate(owner.id(), "Stripe").getId();

		assertThat(mvc.get().uri("/api/v1/companies/" + companyId).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(send("PUT", "/api/v1/companies/" + companyId, other, "{\"name\":\"Hijacked\"}"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.get().uri("/api/v1/companies/" + companyId + "/contacts").with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.get().uri("/api/v1/companies").with(apiAuth.bearer(other))).bodyJson()
			.extractingPath("$")
			.asArray()
			.isEmpty();
		assertThat(companies.get(owner.id(), companyId).name()).isEqualTo("Stripe");
	}

	@Test
	void cannotAddContactToAnotherUsersCompany() {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long companyId = companies.findOrCreate(owner.id(), "Stripe").getId();

		assertThat(send("POST", "/api/v1/companies/" + companyId + "/contacts", other, CONTACT_JSON))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(contactCount(companyId)).isZero();
	}

	@Test
	void cannotEditOrDeleteAnotherUsersContact() throws Exception {
		TestUser owner = testUsers.create();
		TestUser other = testUsers.create();
		long companyId = companies.findOrCreate(owner.id(), "Stripe").getId();
		long contactId = createContact(owner, companyId);

		assertThat(send("PUT", "/api/v1/contacts/" + contactId, other, "{\"name\":\"Mallory\"}"))
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(mvc.delete().uri("/api/v1/contacts/" + contactId).with(apiAuth.bearer(other)))
			.hasStatus(HttpStatus.NOT_FOUND);

		assertThat(contactCount(companyId)).isEqualTo(1);
		String name = jdbc.sql("SELECT name FROM contacts WHERE id = ?").param(contactId).query(String.class).single();
		assertThat(name).isEqualTo("Ada Lovelace");
	}

	@Test
	void invalidContactEmailIs400WithFieldError() {
		TestUser u = testUsers.create();
		long companyId = companies.findOrCreate(u.id(), "Stripe").getId();
		MvcTestResult result = send("POST", "/api/v1/companies/" + companyId + "/contacts", u,
				"{\"name\":\"Ada\",\"email\":\"not-an-email\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("email");
		assertThat(contactCount(companyId)).isZero();
	}

	@Test
	void nonHttpLinkedinUrlIs400WithFieldError() {
		TestUser u = testUsers.create();
		long companyId = companies.findOrCreate(u.id(), "Stripe").getId();
		MvcTestResult result = send("POST", "/api/v1/companies/" + companyId + "/contacts", u,
				"{\"name\":\"Ada\",\"linkedinUrl\":\"ftp://linkedin.com/in/ada\"}");
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("linkedinUrl");
	}

}

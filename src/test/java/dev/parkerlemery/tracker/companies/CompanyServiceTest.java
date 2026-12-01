package dev.parkerlemery.tracker.companies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.common.BadRequestException;
import dev.parkerlemery.tracker.common.ConflictException;
import dev.parkerlemery.tracker.common.NotFoundException;
import dev.parkerlemery.tracker.support.TestUsers;

@IntegrationTest
class CompanyServiceTest {

	@Autowired
	CompanyService companies;

	@Autowired
	TestUsers testUsers;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	JdbcClient jdbc;

	@Test
	void findOrCreateIsCaseAndWhitespaceInsensitive() {
		TestUsers.TestUser u = testUsers.create();
		Company a = companies.findOrCreate(u.id(), "Stripe");
		Company b = companies.findOrCreate(u.id(), "  stripe ");
		assertThat(b.getId()).isEqualTo(a.getId());
		assertThat(b.getName()).isEqualTo("Stripe"); // keeps the first spelling
	}

	@Test
	void findOrCreateCollapsesInnerWhitespace() {
		TestUsers.TestUser u = testUsers.create();
		Company a = companies.findOrCreate(u.id(), "  Jane \t Street  ");
		assertThat(a.getName()).isEqualTo("Jane Street");
		assertThat(companies.findOrCreate(u.id(), "jane street").getId()).isEqualTo(a.getId());
	}

	@Test
	void findOrCreateIsPerUser() {
		TestUsers.TestUser u = testUsers.create();
		TestUsers.TestUser other = testUsers.create();
		Company mine = companies.findOrCreate(u.id(), "Stripe");
		Company theirs = companies.findOrCreate(other.id(), "Stripe");
		assertThat(theirs.getId()).isNotEqualTo(mine.getId());
		assertThat(theirs.getUserId()).isEqualTo(other.id());
	}

	@Test
	void findOrCreateRejectsBlankName() {
		TestUsers.TestUser u = testUsers.create();
		assertThatThrownBy(() -> companies.findOrCreate(u.id(), "   ")).isInstanceOf(BadRequestException.class);
	}

	@Test
	void renameToExistingNameIsConflict() {
		TestUsers.TestUser u = testUsers.create();
		companies.findOrCreate(u.id(), "Stripe");
		Company acme = companies.findOrCreate(u.id(), "Acme");
		assertThatThrownBy(() -> companies.update(u.id(), acme.getId(), new CompanyUpdate(" STRIPE ", null, null)))
			.isInstanceOf(ConflictException.class)
			.hasMessage("A company named STRIPE already exists");
		assertThat(companies.get(u.id(), acme.getId()).name()).isEqualTo("Acme");
	}

	@Test
	void renameChangingOnlyCaseOfOwnNameIsAllowed() {
		TestUsers.TestUser u = testUsers.create();
		Company acme = companies.findOrCreate(u.id(), "acme");
		CompanyView view = companies.update(u.id(), acme.getId(),
				new CompanyUpdate("Acme", " acme.com ", "https://acme.com"));
		assertThat(view).isEqualTo(new CompanyView(acme.getId(), "Acme", "acme.com", "https://acme.com", 0));
	}

	@Test
	void otherUsersCompanyIsNotFound() {
		TestUsers.TestUser u = testUsers.create();
		TestUsers.TestUser other = testUsers.create();
		Company company = companies.findOrCreate(u.id(), "Stripe");
		assertThatThrownBy(() -> companies.get(other.id(), company.getId())).isInstanceOf(NotFoundException.class);
		assertThatThrownBy(() -> companies.requireOwned(other.id(), company.getId()))
			.isInstanceOf(NotFoundException.class);
		assertThatThrownBy(
				() -> companies.update(other.id(), company.getId(), new CompanyUpdate("Hijacked", null, null)))
			.isInstanceOf(NotFoundException.class);
		assertThat(companies.get(u.id(), company.getId()).name()).isEqualTo("Stripe");
	}

	@Test
	void listIsAlphabeticalAndCountsApplications() {
		TestUsers.TestUser u = testUsers.create();
		Company zeta = companies.findOrCreate(u.id(), "zeta");
		Company alpha = companies.findOrCreate(u.id(), "Alpha");
		Company beta = companies.findOrCreate(u.id(), "beta");
		jdbc.sql("""
				INSERT INTO applications (user_id, company_id, title, status, last_status_change_at)
				VALUES (?, ?, 'Engineer', 'SAVED', now()), (?, ?, 'Manager', 'SAVED', now())
				""").params(u.id(), beta.getId(), u.id(), beta.getId()).update();

		assertThat(companies.list(u.id())).containsExactly(
				new CompanyView(alpha.getId(), "Alpha", null, null, 0),
				new CompanyView(beta.getId(), "beta", null, null, 2),
				new CompanyView(zeta.getId(), "zeta", null, null, 0));
		assertThat(companies.get(u.id(), beta.getId()).applicationCount()).isEqualTo(2);
	}

	@Test
	void findOrCreateInsideOuterTransactionDoesNotAbortIt() {
		TestUsers.TestUser u = testUsers.create();
		Long count = tx.execute(status -> {
			Company first = companies.findOrCreate(u.id(), "Datadog");
			Company second = companies.findOrCreate(u.id(), "DATADOG");
			assertThat(second.getId()).isEqualTo(first.getId());
			// A transaction aborted by a unique violation would fail this query.
			return jdbc.sql("SELECT count(*) FROM companies WHERE user_id = ?").param(u.id())
				.query(Long.class)
				.single();
		});
		assertThat(count).isEqualTo(1L);
	}

}

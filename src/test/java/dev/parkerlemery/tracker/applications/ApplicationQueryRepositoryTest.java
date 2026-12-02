package dev.parkerlemery.tracker.applications;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.parkerlemery.tracker.IntegrationTest;
import dev.parkerlemery.tracker.resumes.ResumeRequest;
import dev.parkerlemery.tracker.resumes.ResumeService;
import dev.parkerlemery.tracker.support.TestUsers;
import dev.parkerlemery.tracker.support.TestUsers.TestUser;

@IntegrationTest
class ApplicationQueryRepositoryTest {

	@Autowired
	ApplicationQueryRepository queries;

	@Autowired
	JobApplicationService applications;

	@Autowired
	ApplicationStatusService statuses;

	@Autowired
	ResumeService resumes;

	@Autowired
	TestUsers testUsers;

	@Autowired
	Clock clock;

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private long create(TestUser u, String company, String title, ApplicationStatus initial, Instant at) {
		return create(u, company, title, null, initial, at);
	}

	private long create(TestUser u, String company, String title, String notes, ApplicationStatus initial,
			Instant at) {
		var cmd = new CreateApplicationCommand(company, title, null, null, null, null, null, null, null, null, notes,
				null, initial, at);
		return applications.create(u.id(), cmd).id();
	}

	private static ApplicationSearch query(String q) {
		return new ApplicationSearch(Set.of(), q, null, 0, 25);
	}

	private static List<Long> ids(ApplicationPage page) {
		return page.items().stream().map(ApplicationSummary::id).toList();
	}

	@Test
	void filtersByMultipleStatuses() {
		TestUser u = testUsers.create();
		long saved = create(u, "Acme", "Engineer", SAVED, null);
		long applied = create(u, "Acme", "Engineer II", APPLIED, null);
		long oa = create(u, "Acme", "Engineer III", OA, null);
		create(u, "Acme", "Engineer IV", INTERVIEW, null);

		ApplicationPage page = queries.search(u.id(), new ApplicationSearch(EnumSet.of(APPLIED, OA), null, null, 0, 25));

		assertThat(ids(page)).containsExactlyInAnyOrder(applied, oa);
		assertThat(page.total()).isEqualTo(2);
		assertThat(ids(queries.search(u.id(), query(null)))).contains(saved).hasSize(4);
	}

	@Test
	void companyNameMatchIsPartialAndCaseInsensitive() {
		TestUser u = testUsers.create();
		long stripe = create(u, "Stripe", "Backend Engineer", SAVED, null);
		create(u, "Plaid", "Backend Engineer", SAVED, null);

		ApplicationPage page = queries.search(u.id(), query("strip"));

		assertThat(ids(page)).containsExactly(stripe);
		assertThat(page.items().getFirst().companyName()).isEqualTo("Stripe");
	}

	@Test
	void notesMatchUsesStemming() {
		TestUser u = testUsers.create();
		long match = create(u, "Acme", "Engineer", "interviewing with the platform team", SAVED, null);
		create(u, "Acme", "Designer", "no notes of interest", SAVED, null);

		assertThat(ids(queries.search(u.id(), query("interview")))).containsExactly(match);
	}

	@Test
	void percentAndUnderscoreAreLiteral() {
		TestUser u = testUsers.create();
		long remote = create(u, "Acme", "100% Remote Engineer", SAVED, null);
		create(u, "Acme", "Engineer 1000", SAVED, null);
		long underscore = create(u, "Acme", "snake_case Engineer", SAVED, null);
		create(u, "Acme", "snakeXcase Engineer", SAVED, null);

		assertThat(ids(queries.search(u.id(), query("100%")))).containsExactly(remote);
		assertThat(ids(queries.search(u.id(), query("e_c")))).containsExactly(underscore);
	}

	@Test
	void quotesAndEmojiDoNotBreakSearch() {
		TestUser u = testUsers.create();
		long rocket = create(u, "Acme", "Rocket 🚀 Engineer", SAVED, null);
		long quoted = create(u, "O'Reilly", "Editor", SAVED, null);

		assertThat(ids(queries.search(u.id(), query("🚀")))).containsExactly(rocket);
		assertThat(ids(queries.search(u.id(), query("o'reilly")))).containsExactly(quoted);
		assertThat(queries.search(u.id(), query("\"unterminated 'quote \\ -not or")).items()).isEmpty();
	}

	@Test
	void blankQueryMeansNoTextFilter() {
		TestUser u = testUsers.create();
		create(u, "Acme", "Engineer", SAVED, null);
		create(u, "Plaid", "Designer", SAVED, null);

		assertThat(queries.search(u.id(), query("   ")).total()).isEqualTo(2);
		assertThat(queries.search(u.id(), query("")).total()).isEqualTo(2);
	}

	@Test
	void neverReturnsOtherUsersApplications() {
		TestUser me = testUsers.create();
		TestUser other = testUsers.create();
		long mine = create(me, "Stripe", "Backend Engineer", APPLIED, null);
		create(other, "Stripe", "Backend Engineer", APPLIED, null);

		assertThat(ids(queries.search(me.id(), query(null)))).containsExactly(mine);
		assertThat(ids(queries.search(me.id(), query("stripe")))).containsExactly(mine);
		assertThat(queries.countByStatus(me.id())).containsEntry(APPLIED, 1L);
	}

	@Test
	void sortsAndPaginates() {
		TestUser u = testUsers.create();
		Instant now = now();
		long beta = create(u, "beta", "Engineer", APPLIED, now.minus(Duration.ofDays(3)));
		long alpha = create(u, "Alpha", "Engineer", APPLIED, now.minus(Duration.ofDays(1)));
		long gamma = create(u, "gamma", "Engineer", SAVED, now.minus(Duration.ofDays(2)));

		assertThat(ids(sorted(u, ApplicationSort.RECENT_ACTIVITY, 0, 3))).containsExactly(alpha, gamma, beta);
		assertThat(ids(sorted(u, ApplicationSort.APPLIED_DATE, 0, 3))).containsExactly(alpha, beta, gamma);
		assertThat(ids(sorted(u, ApplicationSort.COMPANY, 0, 3))).containsExactly(alpha, beta, gamma);
		assertThat(ids(sorted(u, null, 0, 3))).containsExactly(alpha, gamma, beta);

		ApplicationPage first = sorted(u, ApplicationSort.COMPANY, 0, 2);
		ApplicationPage second = sorted(u, ApplicationSort.COMPANY, 1, 2);
		assertThat(ids(first)).containsExactly(alpha, beta);
		assertThat(ids(second)).containsExactly(gamma);
		assertThat(second.total()).isEqualTo(3);
		assertThat(second.page()).isEqualTo(1);
		assertThat(second.size()).isEqualTo(2);
	}

	@Test
	void companySortBreaksTiesByNewestCreated() {
		TestUser u = testUsers.create();
		long older = create(u, "Acme", "Engineer", SAVED, null);
		long newer = create(u, "acme", "Designer", SAVED, null);

		assertThat(ids(sorted(u, ApplicationSort.COMPANY, 0, 25))).containsExactly(newer, older);
	}

	@Test
	void summaryCarriesDisplayFields() {
		TestUser u = testUsers.create();
		long resumeId = resumes.create(u.id(), new ResumeRequest("Backend v2", null)).id();
		Instant applied = now().minus(Duration.ofDays(2));
		var cmd = new CreateApplicationCommand("Stripe", "Backend Engineer", null, "Remote", null, resumeId, null,
				null, null, null, null, null, APPLIED, applied);
		long id = applications.create(u.id(), cmd).id();
		Instant oaAt = now().minus(Duration.ofDays(1));
		statuses.changeStatus(u.id(), id, OA, oaAt, APPLIED);

		ApplicationSummary s = queries.search(u.id(), query(null)).items().getFirst();

		assertThat(s).isEqualTo(new ApplicationSummary(id, "Stripe", "Backend Engineer", OA, "Remote", applied, oaAt,
				"Backend v2"));
	}

	@Test
	void countByStatusIncludesZeros() {
		TestUser u = testUsers.create();
		create(u, "Acme", "Engineer", APPLIED, null);
		create(u, "Acme", "Engineer II", APPLIED, null);
		create(u, "Acme", "Engineer III", OA, null);

		Map<ApplicationStatus, Long> counts = queries.countByStatus(u.id());

		assertThat(counts).containsOnlyKeys(ApplicationStatus.values());
		assertThat(counts).containsEntry(APPLIED, 2L).containsEntry(OA, 1L).containsEntry(SAVED, 0L);
		assertThat(Arrays.stream(ApplicationStatus.values()).mapToLong(counts::get).sum()).isEqualTo(3);
		assertThat(queries.countByStatus(testUsers.create().id()).values()).allMatch(c -> c == 0L);
	}

	@Test
	void countByStatusFollowsTheSearchTextLikeSearchDoes() {
		TestUser u = testUsers.create();
		TestUser other = testUsers.create();
		create(u, "Pinegrove", "Engineer", APPLIED, null);
		create(u, "Pinegrove", "Designer", OA, null);
		create(u, "Acme", "100% remote engineer", APPLIED, null);
		create(other, "Pinegrove", "Engineer", APPLIED, null);

		Map<ApplicationStatus, Long> pinegrove = queries.countByStatus(u.id(), "pinegrove");
		assertThat(pinegrove).containsOnlyKeys(ApplicationStatus.values());
		assertThat(pinegrove).containsEntry(APPLIED, 1L).containsEntry(OA, 1L).containsEntry(SAVED, 0L);
		// The same matching as search(): % is literal, so "100%" matches only the Acme title.
		assertThat(queries.countByStatus(u.id(), "100%")).containsEntry(APPLIED, 1L).containsEntry(OA, 0L);
		assertThat(queries.countByStatus(u.id(), "50%").values()).allMatch(c -> c == 0L);
		for (String q : new String[] { "pinegrove", "100%", "engineer" }) {
			long total = queries.countByStatus(u.id(), q).values().stream().mapToLong(Long::longValue).sum();
			assertThat(total).as(q).isEqualTo(queries.search(u.id(), query(q)).total());
		}
		assertThat(queries.countByStatus(u.id(), "  ")).isEqualTo(queries.countByStatus(u.id()));
		assertThat(queries.countByStatus(u.id(), null)).containsEntry(APPLIED, 2L);
	}

	@Test
	void searchNormalizesPageAndSize() {
		assertThat(new ApplicationSearch(null, null, null, -3, 0)).isEqualTo(
				new ApplicationSearch(Set.of(), null, ApplicationSort.RECENT_ACTIVITY, 0, 1));
		assertThat(new ApplicationSearch(null, null, null, 0, 500).size()).isEqualTo(100);
	}

	@Test
	void searchDropsNullStatuses() {
		Set<ApplicationStatus> withNull = new java.util.HashSet<>(Arrays.asList(APPLIED, null));

		assertThat(new ApplicationSearch(withNull, null, null, 0, 25).statuses()).containsExactly(APPLIED);
	}

	@Test
	void escapeLikePrefixesWildcardsAndBackslash() {
		assertThat(ApplicationQueryRepository.escapeLike("100%")).isEqualTo("100\\%");
		assertThat(ApplicationQueryRepository.escapeLike("a_b")).isEqualTo("a\\_b");
		assertThat(ApplicationQueryRepository.escapeLike("c:\\dir")).isEqualTo("c:\\\\dir");
		assertThat(ApplicationQueryRepository.escapeLike("plain")).isEqualTo("plain");
	}

	private ApplicationPage sorted(TestUser u, ApplicationSort sort, int page, int size) {
		return queries.search(u.id(), new ApplicationSearch(Set.of(), null, sort, page, size));
	}

}

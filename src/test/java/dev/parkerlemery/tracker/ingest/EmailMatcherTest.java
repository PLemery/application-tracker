package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.parkerlemery.tracker.applications.ApplicationStatus;

/** {@link EmailMatcher}: linking an email to one of the owner's applications. */
class EmailMatcherTest {

	private final EmailMatcher matcher = new EmailMatcher();

	@Test
	void matchesBySenderDomain() {
		var result = matcher.match(email("jobs@stripe.com", null, "Thanks for applying", ""), EmailExtraction.NONE,
				DetectedStatus.APPLIED, List.of(app(1, "Stripe", null, "Software Engineer"),
						app(2, "Acme", null, "Software Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void matchesByStoredCompanyDomain() {
		var result = matcher.match(email("recruiting@squareup.com", null, "Interview", ""), EmailExtraction.NONE,
				DetectedStatus.INTERVIEW, List.of(app(7, "Block", "squareup.com", "Backend Engineer"),
						app(8, "Acme", null, "Backend Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(7));
	}

	@Test
	void atsSenderMatchesByDisplayNameThenSubject() {
		var candidates = List.of(app(1, "Lumora", null, "Data Analyst"), app(2, "Acme", null, "Data Analyst"));

		var byName = matcher.match(email("no-reply@us.greenhouse-mail.io", "Lumora Hiring Team",
				"Your application to Acme", ""), EmailExtraction.NONE, DetectedStatus.APPLIED, candidates);
		var bySubject = matcher.match(email("no-reply@us.greenhouse-mail.io", "Hiring Team",
				"Your application to Lumora", ""), EmailExtraction.NONE, DetectedStatus.APPLIED, candidates);

		assertThat(byName).isEqualTo(MatchResult.matched(1));
		assertThat(bySubject).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void higherLevelWinsOverBodyMention() {
		var result = matcher.match(
				email("no-reply@greenhouse.io", null, "Update on your Acme application",
						"Unlike Globex, we move fast."),
				EmailExtraction.NONE, DetectedStatus.REJECTED,
				List.of(app(1, "Acme", null, "Engineer"), app(2, "Globex", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void bodyBeyondFirst2000CharsIsIgnored() {
		var result = matcher.match(email("no-reply@greenhouse.io", null, "Update", "x ".repeat(1001) + "Acme"),
				EmailExtraction.NONE, DetectedStatus.REJECTED, List.of(app(1, "Acme", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void twoCompaniesAtSameLevelIsAmbiguous() {
		var result = matcher.match(email("no-reply@greenhouse.io", null, "Acme and Globex merger", ""),
				EmailExtraction.NONE, DetectedStatus.INTERVIEW, List.of(app(1, "Acme", null, "Engineer"),
						app(2, "Globex", null, "Engineer"), app(3, "Acme Inc.", null, "Analyst")));

		assertThat(result).isEqualTo(MatchResult.ambiguous(List.of(1L, 2L, 3L)));
	}

	@Test
	void extractedCompanyNamingTheCandidateMatches() {
		var result = matcher.match(email("no-reply@greenhouse.io", null, "Thanks for applying to Stripe", ""),
				new EmailExtraction("Stripe", null, 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Stripe, Inc.", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void twoRolesAtCompanyResolvedByExtractedTitle() {
		var result = matcher.match(email("jobs@stripe.com", null, "Interview", ""),
				new EmailExtraction("Stripe", "Data Analyst", 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Stripe", null, "Software Engineer"), app(2, "Stripe", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.matched(2));
	}

	@Test
	void twoRolesMatchingExtractedTitleIsAmbiguousBetweenThem() {
		var result = matcher.match(email("jobs@stripe.com", null, "Interview", ""),
				new EmailExtraction("Stripe", "Software Engineer", 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Stripe", null, "Software Engineer, Backend"),
						app(2, "Stripe", null, "Software Engineer, Frontend"), app(3, "Stripe", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.ambiguous(List.of(1L, 2L)));
	}

	@Test
	void twoRolesAtCompanyWithoutTitleIsAmbiguous() {
		var result = matcher.match(email("jobs@stripe.com", null, "Interview", ""), EmailExtraction.NONE,
				DetectedStatus.INTERVIEW,
				List.of(app(1, "Stripe", null, "Software Engineer"), app(2, "Stripe", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.ambiguous(List.of(1L, 2L)));
	}

	@Test
	void confirmationWithNewTitleAtKnownCompanyIsNone() {
		var result = matcher.match(email("jobs@stripe.com", null, "Thanks for applying", ""),
				new EmailExtraction("Stripe", "Product Manager", 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Stripe", null, "Software Engineer"), app(2, "Stripe", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void nonConfirmationWithUnmatchedTitleIsAmbiguous() {
		var result = matcher.match(email("jobs@stripe.com", null, "Update", ""),
				new EmailExtraction("Stripe", "Product Manager", 0.95), DetectedStatus.REJECTED,
				List.of(app(1, "Stripe", null, "Software Engineer"), app(2, "Stripe", null, "Data Analyst"),
						app(3, "Acme", null, "Product Manager")));

		assertThat(result).isEqualTo(MatchResult.ambiguous(List.of(1L, 2L)));
	}

	@Test
	void shortCompanyNamesNeedSenderOrDisplayNameMatch() {
		var candidates = List.of(app(1, "X", null, "Engineer"));

		var fromText = matcher.match(email("no-reply@greenhouse.io", null, "Your X application", "Thanks from X"),
				new EmailExtraction("X", null, 0.95), DetectedStatus.APPLIED, candidates);
		var fromDisplayName = matcher.match(email("no-reply@greenhouse.io", "X Recruiting", "Hello", ""),
				EmailExtraction.NONE, DetectedStatus.APPLIED, candidates);
		var fromSender = matcher.match(email("jobs@x.com", null, "Hello", ""), EmailExtraction.NONE,
				DetectedStatus.APPLIED, candidates);

		assertThat(fromText).isEqualTo(MatchResult.none());
		assertThat(fromDisplayName).isEqualTo(MatchResult.matched(1));
		assertThat(fromSender).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void noCandidatesIsNone() {
		var result = matcher.match(email("jobs@stripe.com", null, "Thanks", ""), EmailExtraction.NONE,
				DetectedStatus.APPLIED, List.of());

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void unmentionedCompanyIsNone() {
		var result = matcher.match(email("no-reply@greenhouse.io", "Hiring Team", "Thanks", "We got it."),
				EmailExtraction.NONE, DetectedStatus.APPLIED, List.of(app(1, "Acme", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void extractedCompanyVetoesBodyMatch() {
		var result = matcher.match(
				email("no-reply@greenhouse.io", "Hiring Team", "Next steps", "Please block 30 minutes for a call."),
				new EmailExtraction("Northwind", null, 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Block", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void extractedCompanyThatIsACandidateWins() {
		var result = matcher.match(
				email("no-reply@greenhouse.io", "Hiring Team", "Next steps", "Please block 30 minutes for a call."),
				new EmailExtraction("Acme", null, 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Block", null, "Engineer"), app(2, "Acme", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(2));
	}

	@Test
	void unknownCompanySenderNeverMatchesFromBodyText() {
		var candidates = List.of(app(1, "Block", null, "Engineer"));

		var fromBody = matcher.match(email("talent@northwind.com", "Northwind Talent", "Next steps",
				"Please block 30 minutes for a call."), EmailExtraction.NONE, DetectedStatus.INTERVIEW, candidates);
		var fromSubject = matcher.match(email("talent@northwind.com", null, "Block your calendar", ""),
				EmailExtraction.NONE, DetectedStatus.INTERVIEW, candidates);
		var fromDisplayName = matcher.match(email("talent@northwind.com", "Block via Northwind", "Hi", ""),
				EmailExtraction.NONE, DetectedStatus.INTERVIEW, candidates);

		assertThat(fromBody).isEqualTo(MatchResult.none());
		assertThat(fromSubject).isEqualTo(MatchResult.none());
		assertThat(fromDisplayName).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void storedNameWithLegalSuffixMatchesTheBareName() {
		var result = matcher.match(email("no-reply@greenhouse.io", null, "Thanks for applying to Stripe", ""),
				EmailExtraction.NONE, DetectedStatus.APPLIED, List.of(app(1, "Stripe, Inc.", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void jobSiteDisplayNameDoesNotNameTheJobSiteItself() {
		var result = matcher.match(
				email("jobalerts-noreply@linkedin.com", "LinkedIn Job Alerts", "New jobs for you", ""),
				EmailExtraction.NONE, DetectedStatus.IGNORE, List.of(app(1, "LinkedIn", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.none());
	}

	@Test
	void senderDomainMatchIsNeverVetoedByExtraction() {
		var byName = matcher.match(email("jobs@stripe.com", null, "Thanks for applying", ""),
				new EmailExtraction("Stripe Payments", null, 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Stripe", null, "Engineer")));
		var byStoredDomain = matcher.match(email("recruiting@squareup.com", null, "Thanks for applying", ""),
				new EmailExtraction("Square", null, 0.95), DetectedStatus.APPLIED,
				List.of(app(7, "Block", "squareup.com", "Engineer")));
		var notRerouted = matcher.match(email("jobs@stripe.com", null, "Thanks for applying", ""),
				new EmailExtraction("Acme", null, 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Stripe", null, "Engineer"), app(2, "Acme", null, "Engineer")));

		assertThat(byName).isEqualTo(MatchResult.matched(1));
		assertThat(byStoredDomain).isEqualTo(MatchResult.matched(7));
		assertThat(notRerouted).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void displayNameMatchIsNeverVetoedByExtraction() {
		var candidates = List.of(app(1, "Lumora", null, "Engineer"), app(2, "Acme", null, "Engineer"));

		var vetoed = matcher.match(email("no-reply@greenhouse.io", "Lumora Hiring Team", "Thanks", ""),
				new EmailExtraction("Northwind", null, 0.95), DetectedStatus.APPLIED, candidates);
		var rerouted = matcher.match(email("no-reply@greenhouse.io", "Lumora Hiring Team", "Thanks", ""),
				new EmailExtraction("Acme", null, 0.95), DetectedStatus.APPLIED, candidates);

		assertThat(vetoed).isEqualTo(MatchResult.matched(1));
		assertThat(rerouted).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void extractionContainingHitKeyDoesNotVeto() {
		var result = matcher.match(
				email("no-reply@greenhouse.io", "Hiring Team", "Next steps", "Thanks for your interest in Stripe."),
				new EmailExtraction("Stripe Payments", null, 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Stripe", null, "Engineer")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	// Tuning round 2, addendum.

	@Test
	void placeholderApplicationMatchesAnyTitleAtItsCompany() {
		var result = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Thanks", ""),
				new EmailExtraction("Contoso", "Data Analyst", 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Contoso", null, EmailMatcher.PLACEHOLDER_TITLE), app(2, "Acme", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.matched(1));
	}

	@Test
	void realTitleMatchBeatsThePlaceholder() {
		var result = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Thanks", ""),
				new EmailExtraction("Contoso", "Data Analyst", 0.95), DetectedStatus.INTERVIEW,
				List.of(app(1, "Contoso", null, EmailMatcher.PLACEHOLDER_TITLE), app(2, "Contoso", null, "Data Analyst")));

		assertThat(result).isEqualTo(MatchResult.matched(2));
	}

	@Test
	void exactTitlePicksBetweenOverlappingTitles() {
		var candidates = List.of(app(1, "Contoso", null, "Software Engineer Intern"),
				app(2, "Contoso", null, "Software Engineer Summer Intern"),
				app(3, "Contoso", null, "Software Developer Co-op/Intern"), app(4, "Contoso", null, "Software Developer"));

		var byReqTitle = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Update", ""),
				new EmailExtraction("Contoso", "R0003986 Software Engineer Intern", 0.95), DetectedStatus.REJECTED,
				candidates);
		var byExact = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Update", ""),
				new EmailExtraction("Contoso", "Software Developer Co-op/Intern", 0.95), DetectedStatus.REJECTED,
				candidates);
		var byText = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team",
				"Your application for R0003986 Software Engineer Intern", ""), EmailExtraction.NONE,
				DetectedStatus.REJECTED, candidates);
		var unclear = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Update", ""),
				new EmailExtraction("Contoso", "Software", 0.95), DetectedStatus.REJECTED, candidates);

		assertThat(byReqTitle).isEqualTo(MatchResult.matched(1));
		assertThat(byExact).isEqualTo(MatchResult.matched(3));
		assertThat(byText).isEqualTo(MatchResult.matched(1));
		assertThat(unclear.kind()).isEqualTo(MatchResult.Kind.AMBIGUOUS);
	}

	// Tuning round 2, review fix round.

	@Test
	void incidentalWordIsNeverTheNamedTitle() {
		var analyst = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Update",
				"Unfortunately we will not be moving forward with your candidacy. You may want to look at our Analyst openings."),
				EmailExtraction.NONE, DetectedStatus.REJECTED,
				List.of(app(1, "Contoso", null, "Analyst"), app(2, "Contoso", null, "Software Engineer")));
		var intern = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Update",
				"Unfortunately we will not be moving forward with your candidacy. Our Intern program is very competitive."),
				EmailExtraction.NONE, DetectedStatus.REJECTED,
				List.of(app(1, "Contoso", null, "Intern"), app(2, "Contoso", null, "Data Analyst Intern")));

		assertThat(analyst.kind()).isEqualTo(MatchResult.Kind.AMBIGUOUS);
		assertThat(intern.kind()).isEqualTo(MatchResult.Kind.AMBIGUOUS);
	}

	@Test
	void longerTitleWithAnotherSpecialtyIsNotTheShorterOne() {
		var result = matcher.match(email("no-reply@greenhouse.io", "Contoso Hiring Team", "Thanks", ""),
				new EmailExtraction("Contoso", "Software Engineer Intern - Mobile", 0.95), DetectedStatus.APPLIED,
				List.of(app(1, "Contoso", null, "Software Engineer Intern"),
						app(2, "Contoso", null, "Software Engineer Intern - Data")));

		assertThat(result).isNotEqualTo(MatchResult.matched(1));
	}

	private static EmailMessage email(String from, String fromName, String subject, String body) {
		return new EmailMessage("<id@test>", from, fromName, subject, Instant.parse("2026-12-06T12:00:00Z"), body);
	}

	private static MatchCandidate app(long id, String company, String domain, String title) {
		return new MatchCandidate(id, company, domain, title, ApplicationStatus.APPLIED);
	}

}

package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link Names}: the string and domain helpers the matcher compares with. */
class NamesTest {

	@Test
	void companyKeyDropsLegalSuffixAndPunctuation() {
		assertThat(Names.companyKey("Stripe, Inc.")).isEqualTo("stripe");
		assertThat(Names.companyKey("Acme LLC")).isEqualTo("acme");
		assertThat(Names.companyKey("Globex Corporation")).isEqualTo("globex");
		assertThat(Names.companyKey("Initech Ltd")).isEqualTo("initech");
		assertThat(Names.companyKey("Siemens GmbH")).isEqualTo("siemens");
		assertThat(Names.companyKey("Barclays plc")).isEqualTo("barclays");
		assertThat(Names.companyKey("Ford Motor Company")).isEqualTo("fordmotor");
		assertThat(Names.companyKey("Jane Street")).isEqualTo("janestreet");
		assertThat(Names.companyKey("AT&T")).isEqualTo("att");
	}

	@Test
	void companyKeyKeepsASuffixWordThatIsTheWholeName() {
		assertThat(Names.companyKey("Company")).isEqualTo("company");
	}

	@Test
	void companyKeyOfNullOrBlankIsEmpty() {
		assertThat(Names.companyKey(null)).isEmpty();
		assertThat(Names.companyKey("  ")).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "no-reply@greenhouse.io", "no-reply@us.greenhouse-mail.io", "a@lever.co", "a@hire.lever.co",
			"a@ashbyhq.com", "a@smartrecruiters.com", "a@icims.com", "a@jobvite.com", "a@workablemail.com",
			"jobs-noreply@linkedin.com", "a@indeed.com", "a@indeedemail.com", "a@hackerrank.com", "a@codesignal.com",
			"me@gmail.com", "me@outlook.com", "me@yahoo.com" })
	void senderCompanyKeyIsEmptyForAtsAndMailProviders(String from) {
		assertThat(Names.senderCompanyKey(from)).isEmpty();
	}

	@Test
	void senderCompanyKeyOfWorkdayIsTheTenant() {
		assertThat(Names.senderCompanyKey("noreply@acme.wd5.myworkday.com")).contains("acme");
	}

	@Test
	void senderCompanyKeyIsTheRegistrableLabel() {
		assertThat(Names.senderCompanyKey("jobs@mail.stripe.com")).contains("stripe");
		assertThat(Names.senderCompanyKey("jobs@stripe.com")).contains("stripe");
		assertThat(Names.senderCompanyKey("hr@acme.co.uk")).contains("acme");
		assertThat(Names.senderCompanyKey("hr@jane-street.com")).contains("janestreet");
	}

	@Test
	void senderCompanyKeyIsEmptyForUnusableAddresses() {
		assertThat(Names.senderCompanyKey(null)).isEmpty();
		assertThat(Names.senderCompanyKey("not-an-address")).isEmpty();
		assertThat(Names.senderCompanyKey("x@localhost")).isEmpty();
	}

	@Test
	void domainKeyAcceptsAStoredDomainOrWebsite() {
		assertThat(Names.domainKey("squareup.com")).contains("squareup");
		assertThat(Names.domainKey("https://www.squareup.com/careers")).contains("squareup");
		assertThat(Names.domainKey(null)).isEmpty();
		assertThat(Names.domainKey(" ")).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "no-reply@greenhouse.io", "no-reply@us.greenhouse-mail.io", "a@hire.lever.co",
			"jobs-noreply@linkedin.com", "a@indeedemail.com", "a@codesignal.com", "noreply@acme.wd5.myworkday.com" })
	void jobSiteSendersAreAtsAndJobSites(String from) {
		assertThat(Names.isJobSiteSender(from)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "me@gmail.com", "me@outlook.com", "me@yahoo.com", "jobs@stripe.com", "x@notlinkedin.com" })
	void mailProvidersAndCompaniesAreNotJobSiteSenders(String from) {
		assertThat(Names.isJobSiteSender(from)).isFalse();
	}

	@Test
	void isJobSiteSenderOfNullIsFalse() {
		assertThat(Names.isJobSiteSender(null)).isFalse();
	}

	@Test
	void containsPhraseIsCaseInsensitiveWholeWords() {
		assertThat(Names.containsPhrase("Your application to STRIPE was received", "Stripe")).isTrue();
		assertThat(Names.containsPhrase("Thanks from Jane  Street!", "jane street")).isTrue();
		assertThat(Names.containsPhrase("Update from Stripes Co", "Stripe")).isFalse();
		assertThat(Names.containsPhrase("We use AT&T lines", "AT&T")).isTrue();
		assertThat(Names.containsPhrase("Box", "X")).isFalse();
	}

	@Test
	void containsPhraseIsFalseForNullOrBlank() {
		assertThat(Names.containsPhrase(null, "Stripe")).isFalse();
		assertThat(Names.containsPhrase("Stripe", null)).isFalse();
		assertThat(Names.containsPhrase("Stripe", " ")).isFalse();
	}

	@Test
	void titlesMatchWhenEqualOrOneContainsTheOther() {
		assertThat(Names.titlesMatch("Software Engineer", "Software Engineer, Backend")).isTrue();
		assertThat(Names.titlesMatch("software engineer", "Software  Engineer")).isTrue();
		assertThat(Names.titlesMatch("Senior Software Engineer", "Software Engineer")).isTrue();
		assertThat(Names.titlesMatch("Software Engineer", "Data Analyst")).isFalse();
		assertThat(Names.titlesMatch("Engineer", "Engineering Manager")).isFalse();
	}

	@Test
	void titlesMatchIsFalseForNullOrBlank() {
		assertThat(Names.titlesMatch(null, "Engineer")).isFalse();
		assertThat(Names.titlesMatch("Engineer", " ")).isFalse();
	}

}

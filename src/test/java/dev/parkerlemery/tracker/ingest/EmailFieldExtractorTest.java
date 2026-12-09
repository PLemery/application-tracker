package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link EmailFieldExtractor} over the fixture corpus. */
class EmailFieldExtractorTest {

	private final EmailFieldExtractor extractor = new EmailFieldExtractor();

	@ParameterizedTest(name = "{0} -> {1} / {2}")
	@CsvSource(delimiter = '|', value = {
			"greenhouse-confirmation.eml | Lumora | Backend Engineer",
			"greenhouse-confirmation-interview-boilerplate.eml | Lumora | Platform Engineer",
			"lever-confirmation.eml | Brightpath Labs | Software Engineer, New Grad",
			"ashby-confirmation.eml | Quillstack | Software Engineer",
			"workday-confirmation.eml | Acme | Associate Software Developer",
			"linkedin-easy-apply-sent.eml | Fernway | Java Developer",
			"confirmation-unfortunately-boilerplate.eml | Orbitly | Software Engineer I",
			"recruiter-direct-confirmation.eml | Fernway | Java Developer" })
	void extractsCompanyAndTitle(String file, String company, String title) {
		EmailExtraction result = extractor.extract(EmailFixtures.load(file));

		assertThat(result.company()).isEqualTo(company);
		assertThat(result.title()).isEqualTo(title);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	/**
	 * The guarantee comes from the templates being anchored on confirmation wording, not from the extractor
	 * knowing the status; see {@link #rejectionNamingJobAndCompanyStillExtracts()}. That is safe because an
	 * application is only created from an email classified APPLIED.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "greenhouse-rejection-thanks-opening.eml", "lever-rejection.eml",
			"rejection-unfortunately-only.eml", "bulk-greenhouse-rejection.eml",
			"newsletter-mentions-interview-tips.eml" })
	void noExtractionFromRejectionsOrNewsletters(String file) {
		assertThat(extractor.extract(EmailFixtures.load(file)).confidence()).isLessThan(0.9);
	}

	/** Documents the limit of {@link #noExtractionFromRejectionsOrNewsletters}: the extractor is status-blind. */
	@Test
	void rejectionNamingJobAndCompanyStillExtracts() {
		EmailExtraction result = extract("Update",
				"Thank you for your application for the Backend Engineer position at Lumora. Unfortunately, we have decided to move forward with other candidates.");

		assertThat(result).isEqualTo(new EmailExtraction("Lumora", "Backend Engineer", 0.95));
	}

	@Test
	void overlongTitleIsNotConfident() {
		String title = "Senior " + "Distributed Systems ".repeat(7) + "Engineer";
		EmailExtraction result = extract("Thank you for applying",
				"Thank you for applying for the " + title + " position at Lumora.");

		assertThat(title).hasSizeGreaterThan(120);
		assertThat(result.confidence()).isLessThan(0.9);
	}

	@Test
	void titleSpanningLinesIsNotConfident() {
		EmailExtraction result = extract("Thank you for applying",
				"Thank you for applying for the Software Engineer, New\nGrad position at Lumora.");

		assertThat(result.confidence()).isLessThan(0.9);
	}

	@Test
	void cleansValues() {
		EmailExtraction result = extract("Hi",
				"Thanks for applying to the   Data   Engineer   role at   Orbitly !");

		assertThat(result).isEqualTo(new EmailExtraction("Orbitly", "Data Engineer", 0.95));
	}

	@Test
	void companyOrTitleAloneIsNotConfident() {
		EmailExtraction result = extract("Thank you for applying to Lumora", "We will be in touch.");

		assertThat(result.company()).isEqualTo("Lumora");
		assertThat(result.confidence()).isZero();
	}

	@Test
	void workdayTenantOnlyFillsAMissingCompany() {
		EmailMessage email = new EmailMessage("<t@x>", "acme@acme.wd5.myworkday.com", null,
				"Application Received: Data Analyst", Instant.EPOCH, "Thanks.");

		assertThat(extractor.extract(email)).isEqualTo(new EmailExtraction("Acme", "Data Analyst", 0.95));
	}

	private EmailExtraction extract(String subject, String body) {
		return extractor
			.extract(new EmailMessage("<t@x>", "someone@example.com", null, subject, Instant.EPOCH, body));
	}

}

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

	/**
	 * Real confirmation layouts from the first inbox backfill (tuning pass), anonymized: the same sender, display
	 * name, subject and wording structure with made-up companies.
	 */
	@ParameterizedTest(name = "{0} -> {1} / {2}")
	@CsvSource(delimiter = '|', value = {
			"workday-pipe-subject-confirmation.eml | Northwind Robotics | Robotics Software Intern, BS - Summer 2027",
			"workday-display-name-confirmation.eml | Contoso Labs | Firmware Engineer Intern - Summer 2027",
			"workday-tenant-only-confirmation.eml | Fabrikam | Summer 2027 Internship – Operations – Data Engineering",
			"workday-job-application-line.eml | Tailspin Toys | Summer 2027 Intern, Data Platform",
			"workday-position-listed-below.eml | Woodgrove | Woodgrove Summer Internship Program - Summer 2027 Data Engineering Internship",
			"workday-applied-for-the-position.eml | Litware Bank | Analytics Intern - Summer 2027",
			"workday-reviewing-your-application.eml | Adventure Works | Summer 2027 Analytics Internship",
			"icims-position-of-confirmation.eml | Northwind Traders, Inc | Intern, IT Platforms",
			"icims-application-success.eml | Contoso Systems | SW Test Intern (Summer 2027- Springfield)",
			"icims-thank-you-from.eml | Fabrikam | Cloud Technology Software Engineer Intern, Summer 2027",
			"icims-interest-in-title.eml | Litware | Summer 2027 - Embedded Firmware Intern - Springfield, IL",
			"paylocity-confirmation.eml | Proseware | Software Engineering Intern",
			"adp-confirmation.eml | Contoso | Software Tester Co-op/Intern",
			"rippling-confirmation.eml | fabrikamlabs | Software Engineering Intern, Build Systems",
			"smartrecruiters-application-to-company.eml | Tailwind WTS | Plant Software Engineer Intern",
			"jobvite-application-for-title-at-company.eml | Contoso Co., LLC | ML Software Development Intern",
			"greenhouse-pipe-subject-confirmation.eml | Northwind | Data Engineering Internship, Summer 2027",
			"ashby-applying-to-the-title-at-company.eml | Contoso | Software Engineer, Intern",
			"received-interest-in-title-at-company.eml | Fabrikam | Cloud Software Intern (Summer 2027)" })
	void extractsRealConfirmationLayouts(String file, String company, String title) {
		EmailExtraction result = extractor.extract(EmailFixtures.load(file));

		assertThat(result.company()).isEqualTo(company);
		assertThat(result.title()).isEqualTo(title);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "the", "a", "this", "more than one", "position listed below" })
	void junkWordsAreNeverATitleOrCompany(String junk) {
		EmailExtraction result = extract("Thank you for applying",
				"We are glad you applied for the " + junk + " position. Thank you for applying to " + junk + ".");

		assertThat(result.title()).isNull();
		assertThat(result.company()).isNull();
	}

	@Test
	void titleStartingWithAnArticleIsNotATitle() {
		EmailExtraction result = extract("Applicant Privacy Notice",
				"This notice applies when applying for a job or position with Contoso.");

		assertThat(result.title()).isNull();
	}

	@Test
	void possessiveSignatureGivesTheCompany() {
		EmailExtraction result = extract("Thank you for applying",
				"Your application for Data Analyst has been received.\n\nRegards,\nContoso's Talent Team");

		assertThat(result).isEqualTo(new EmailExtraction("Contoso", "Data Analyst", 0.95));
	}

	@Test
	void positionListedBelowIsNotATitle() {
		EmailExtraction result = extract("Thank you for your submission",
				"Thank you for applying for the position listed below:\n\nA recruiter will review your application.");

		assertThat(result.title()).isNull();
	}

	@Test
	void thankYouAfterAConfirmationSubjectIsNotATitle() {
		EmailExtraction result = extract("Application Received - Thank You!", "We are in receipt of your application.");

		assertThat(result.title()).isNull();
	}

	@Test
	void valueHoldingAnEmailAddressIsRejected() {
		EmailExtraction result = extract("Thank you",
				"This email was intended for pat@example.com\nContoso Robotics · Remote");

		assertThat(result.title()).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Thank you for applying to the Software Engineer Intern (2027 Summer U.S.) position at Contoso!",
			"Thank you for your interest in Software Engineering Intern, Cloud Platform (Summer 2027 U.S.)",
			"Thank You for your interest in Summer 2027 - Embedded Intern" })
	void aJobTitleIsNeverTheCompany(String sentence) {
		EmailExtraction result = extract("Thank you", sentence);

		assertThat(result.company()).isNotIn("Software Engineer Intern", "Software Engineering Intern", "Summer 2027");
	}

	@Test
	void requisitionIdIsCutFromTheTitleButNotTheSeason() {
		assertThat(extract("Hi", "We received your application for the Data Analyst ( R12345 ) position at Contoso.")
			.title()).isEqualTo("Data Analyst");
		assertThat(extract("Hi", "We received your application for the Data Analyst (Summer 2027) position at Contoso.")
			.title()).isEqualTo("Data Analyst (Summer 2027)");
	}

	@Test
	void displayNameGivesTheCompanyOnlyInKnownLayouts() {
		// A person's name on a Workday sender is not the company: the tenant fills in instead.
		EmailMessage person = new EmailMessage("<t@x>", "contoso@myworkday.com", "Jordan Example",
				"Thank you for applying!", Instant.EPOCH, "Your application for Data Analyst has been received.");
		assertThat(extractor.extract(person).company()).isEqualTo("Contoso");
		// A plain display name names the company only on an ATS that sends in the employer's name.
		EmailMessage plain = new EmailMessage("<t@x>", "jordan@contoso-mail.example", "Jordan Example",
				"Thank you for applying!", Instant.EPOCH, "Your application for Data Analyst has been received.");
		assertThat(extractor.extract(plain).company()).isNull();
	}

	@Test
	void workdayTenantTakesTheBodysCapitalization() {
		EmailMessage email = new EmailMessage("<t@x>", "wwi@myworkday.com", null, "Thank You For Applying!",
				Instant.EPOCH, "Your application for Data Analyst has been received. Track it on your WWI candidate profile.");

		assertThat(extractor.extract(email)).isEqualTo(new EmailExtraction("WWI", "Data Analyst", 0.95));
	}

	// Fix round 1.

	@Test
	void talentCommunityInterestGivesNoTitle() {
		EmailExtraction result = extract("Thanks for your interest",
				"Thanks for your interest in Software Engineering opportunities at Contoso. Join our talent community.");

		assertThat(result.title()).isNull();
	}

	@Test
	void titleMustStartWithACapital() {
		assertThat(extract("Hi", "Thank you for your interest in software roles at Contoso.").title()).isNull();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "Jane Doe | rec@hire.lever.co", "Pat from Contoso Recruiting | no-reply@hire.lever.co",
			"Pat Smith, Talent | no-reply@hire.lever.co", "University Careers | no-reply@hire.lever.co" })
	void personOrDepartmentDisplayNameIsNotTheCompany(String name, String address) {
		assertThat(EmailFieldExtractor.displayNameCompany(name, address)).isNull();
	}

	@Test
	void plainDisplayNameNeedsAMailboxAddress() {
		assertThat(EmailFieldExtractor.displayNameCompany("Contoso", "no-reply@hire.lever.co")).isEqualTo("Contoso");
		assertThat(EmailFieldExtractor.displayNameCompany("Contoso", "jane@hire.lever.co")).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Campus Recruiting Team", "Early Careers Recruiting Team", "Global Talent Acquisition Team",
			"University Recruiting Team" })
	void departmentSignatureIsNotTheCompany(String signature) {
		EmailExtraction result = extract("Thank you for applying",
				"Your application for Data Analyst has been received.\n\nBest,\n" + signature);

		assertThat(result.company()).isNull();
	}

	@Test
	void jobviteSubjectCompanyStopsAtTheVerb() {
		assertThat(extract("Your application for Data Analyst at Contoso has been received", "Thanks.").company())
			.isEqualTo("Contoso");
	}

	@Test
	void rejectionOrFillerWordIsNotATitle() {
		assertThat(extract("Application Success: Unfortunately", "Thanks.").title()).isNull();
	}

	@Test
	void titleMayStartLowercaseWhenItsFirstWordHasACapital() {
		assertThat(extract("Application Success: iOS Developer Intern", "Thanks.").title())
			.isEqualTo("iOS Developer Intern");
		assertThat(extract("Application Success: eCommerce Analyst", "Thanks.").title())
			.isEqualTo("eCommerce Analyst");
		assertThat(extract("Application Success: developer", "Thanks.").title()).isNull();
	}

	// Tuning round 2.

	@ParameterizedTest
	@ValueSource(strings = {
			"Thank you for your interest in Contoso. We will review your application.\n\nThis email was intended for Sam Example\nContoso, Inc. · 1 Main St",
			"Thank you for your interest in Contoso. We will review your application. This email was intended for sam@example.com Contoso, Inc. · 1 Main St",
			"Thank you for applying to a role at Contoso! We will review." })
	void footerOrArticleIsNeverATitle(String body) {
		assertThat(extract("Thank you for applying", body).title()).isNull();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Thank you | Thank you for applying for the role of Technology Intern - Columbus, OH and nearby areas. We will be in touch. | Technology Intern - Columbus, OH and nearby areas",
			"Thank you | Thank you for submitting your application for the position of Summer 2027 Intern - Software Engineering.&nbsp;Our team will review it. | Summer 2027 Intern - Software Engineering",
			"Your Application For the Position Applications Programmer Intern | Thank you for your application for the role of Applications Programmer Intern, we will be reviewing it soon. | Applications Programmer Intern",
			"Thank you | Hi Sam, thank you for taking the time to apply for the following position at Contoso: Position: Software Engineering - Intern, Bachelor’s Job Number: JR0286834 We will review. | Software Engineering - Intern, Bachelor's",
			"Thank you | We received your application for the following role: Software Engineer Intern (2026-12557) What happens next? We review. | Software Engineer Intern",
			"Thank you | Your application has been received for R26560 2027 Summer Internship - Software Engineering and we will review it. | 2027 Summer Internship - Software Engineering",
			"Thank you | Thank you for your application for the role of Applications Programmer Intern, we will be reviewing it soon. | Applications Programmer Intern" })
	void extractsRoundTwoTitleLayouts(String subject, String body, String title) {
		assertThat(extract(subject, body).title()).isEqualTo(title);
	}

	@Test
	void followingPositionAtGivesTheCompany() {
		assertThat(extract("Thank you",
				"Thank you for taking the time to apply for the following position at Contoso: Position: Data Analyst Job Number: JR1234567")
			.company()).isEqualTo("Contoso");
	}

	@Test
	void interestInTheRoleThenInTheCompanyGivesBoth() {
		EmailMessage email = new EmailMessage("<t@x>", "contosoautomation@myworkday.com", null, "Thank you for applying",
				Instant.EPOCH,
				"Thank you for your interest in the Co-op, Embedded Software Engineer (Spring or Fall 2027) role. We "
						+ "appreciate you taking the time to apply for this role, as well as for your interest in Contoso Automation.");

		assertThat(extractor.extract(email)).isEqualTo(new EmailExtraction("Contoso Automation",
				"Co-op, Embedded Software Engineer (Spring or Fall 2027)", 0.95));
	}

	@Test
	void icimsSubjectTitleIsNeverTheCompany() {
		EmailMessage email = new EmailMessage("<t@x>", "contoso@icims.com", "Contoso Electric Boat @ icims",
				"Thank You for Applying for the Information Technology, Software Engineering, & Computer Science - 2027 Summer Internship Position at Contoso Electric Boat",
				Instant.EPOCH, "Thank you for applying.");

		assertThat(extractor.extract(email).company()).isEqualTo("Contoso Electric Boat");
	}

	@Test
	void workdayAdminDisplayNameIsNeverTheCompany() {
		EmailExtraction result = extractor.extract(EmailFixtures.load("workday-resume-submission.eml"));

		assertThat(result).isEqualTo(new EmailExtraction("Contoso Financial", "Summer 2027 Technology Intern", 0.95));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Thank you for applying | Thank you for applying for Intern Software Engineer (Summer 2027) at Contoso. We will review. | Intern Software Engineer (Summer 2027)",
			"Thank you for applying for Intern Software Engineer (Summer 2027) at Contoso | We will review. | Intern Software Engineer (Summer 2027)",
			"Thank you for applying | Your application for Software Development Intern (Summer 2027) has been received. | Software Development Intern (Summer 2027)",
			"Thank you for applying | We received your application for Software Development Intern (Summer 2027), and we will review. | Software Development Intern (Summer 2027)",
			"Thank you for applying | Thank you for applying to the Software Applications Intern (Fall 2027) position at Contoso. | Software Applications Intern (Fall 2027)" })
	void titleKeepsItsClosingParenthesis(String subject, String body, String title) {
		assertThat(extract(subject, body).title()).isEqualTo(title);
	}

	// Tuning round 2, addendum.

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Thank you for applying | Thanks for applying to Contoso LLC.. Your application has been received. | Contoso LLC",
			"Thank you | Thank you very much for your recent application to T. Contoso Company. We will review it. | T. Contoso Company",
			"Contoso Application Received | Your application has been received and is under review. | Contoso" })
	void extractsCompanyOnlyConfirmations(String subject, String body, String company) {
		EmailExtraction result = extract(subject, body);

		assertThat(result.company()).isEqualTo(company);
		assertThat(result.title()).isNull();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "Contoso (University) | Contoso", "Contoso Job Ads | Contoso" })
	void displayNameSuffixesThatAreNotTheCompanyAreCut(String name, String company) {
		assertThat(EmailFieldExtractor.displayNameCompany(name, "no-reply@hire.lever.co")).isEqualTo(company);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Thank you | We have received your application to Software Engineer Intern, Software Systems [Summer 2027]. | Software Engineer Intern, Software Systems [Summer 2027]",
			"Thank you | Congratulations on completing your application for the&nbsp;Machine Learning Intern&nbsp;role at Contoso. | Machine Learning Intern" })
	void extractsAddendumTitleLayouts(String subject, String body, String title) {
		assertThat(extract(subject, body).title()).isEqualTo(title);
	}

	@Test
	void receivedYourApplicationToACompanyIsNotATitle() {
		assertThat(extract("Thank you", "We have received your application to Contoso Labs.").title()).isNull();
	}

	@Test
	void workdayInterestInTheTitlePositionGivesTheTitle() {
		EmailMessage email = new EmailMessage("<t@x>", "contoso@myworkday.com", "donotreplycontoso workday",
				"Thank you for applying", Instant.EPOCH,
				"Thank you for your interest in the Software Engineering Intern position. We will review your application.");

		assertThat(extractor.extract(email)).isEqualTo(new EmailExtraction("Contoso", "Software Engineering Intern", 0.95));
	}

	@Test
	void interestInTheTitlePositionAloneGivesNoTitleOffWorkday() {
		assertThat(extract("Thank you", "Thank you for your interest in the Software Engineering Intern position.")
			.title()).isNull();
	}

	@Test
	void interviewInvitationGivesCompanyAndTitle() {
		EmailExtraction result = extract("Interview Invitation for Summer 2027 Internship Program – Software Engineering Intern",
				"Hi Sam,\n\nWe enjoyed your application and would like to move you forward for the Summer 2027 Internship "
						+ "Program – Software Engineering Intern role at Contoso.");

		assertThat(result).isEqualTo(new EmailExtraction("Contoso",
				"Summer 2027 Internship Program – Software Engineering Intern", 0.95));
	}

	@Test
	void phoneInterviewSubjectGivesCompanyAndTitle() {
		assertThat(extract("Phone Interview with Contoso- AI Solutions Intern", "Hi Sam, are you free Tuesday?"))
			.isEqualTo(new EmailExtraction("Contoso", "AI Solutions Intern", 0.95));
	}

	private EmailExtraction extract(String subject, String body) {
		return extractor
			.extract(new EmailMessage("<t@x>", "someone@example.com", null, subject, Instant.EPOCH, body));
	}

}

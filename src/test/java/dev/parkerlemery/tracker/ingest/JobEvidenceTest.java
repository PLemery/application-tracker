package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link JobEvidence}: the two-signal rule for "is this email about a job". */
class JobEvidenceTest {

	@ParameterizedTest
	@ValueSource(strings = { "greenhouse-confirmation.eml", "greenhouse-confirmation-interview-boilerplate.eml",
			"lever-confirmation.eml", "ashby-confirmation.eml", "workday-confirmation.eml",
			"linkedin-easy-apply-sent.eml", "confirmation-unfortunately-boilerplate.eml",
			"recruiter-direct-confirmation.eml" })
	void everyAppliedFixtureIsAboutAJob(String file) {
		assertThat(JobEvidence.score(EmailFixtures.load(file))).isGreaterThanOrEqualTo(JobEvidence.REQUIRED);
	}

	@Test
	void apartmentApplicationIsNotAboutAJob() {
		assertThat(JobEvidence.score(EmailFixtures.load("apartment-application-received.eml")))
			.isLessThan(JobEvidence.REQUIRED);
	}

	@Test
	void eachSignalCountsOnce() {
		assertThat(JobEvidence.score(email("someone@example.com", "Hello", "role role. Role, roles and role!")))
			.isEqualTo(1);
	}

	@Test
	void trustedSenderIsAStrongSignalOnce() {
		EmailMessage oneWord = email("jane.doe@fernway.com", "Hello", "A recruiter will review it.");
		assertThat(JobEvidence.score(oneWord)).isEqualTo(1);
		assertThat(JobEvidence.score(oneWord, true)).isEqualTo(3);
		// A trusted job site is still one strong sender signal, not two.
		assertThat(JobEvidence.score(email("no-reply@us.greenhouse-mail.io", "Hello", "Thanks."), true)).isEqualTo(2);
	}

	@Test
	void jobSiteSenderIsAStrongSignal() {
		assertThat(JobEvidence.score(email("no-reply@us.greenhouse-mail.io", "Hello", "Thanks."))).isEqualTo(2);
		assertThat(JobEvidence.score(email("acme@acme.wd5.myworkday.com", "Hello", "Thanks."))).isEqualTo(2);
	}

	@Test
	void distinctivePhrasesAreStrongSignals() {
		assertThat(JobEvidence.score(email("a@example.com", "Hi", "Thank you for your candidacy."))).isEqualTo(2);
		assertThat(JobEvidence.score(email("a@example.com", "Hi", "Regards, Talent Acquisition"))).isEqualTo(2);
		assertThat(JobEvidence.score(email("a@example.com", "Hi", "applying for the Data Analyst position")))
			.isEqualTo(3);
	}

	@Test
	void signalsAreWholeWords() {
		assertThat(JobEvidence.score(email("a@example.com", "Hi", "jobsite cvsx positional roleplay"))).isZero();
		assertThat(JobEvidence.score(email("a@example.com", "Hi", "Your résumé and CV for the internship")))
			.isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(strings = { "acme+autoreply@talent.icims.eu", "acme+autoreply@talent.icims.com", "acme.hr@adp.com",
			"no-reply@ats.rippling.com", "do-not-reply@mail.paylocity.com", "donotreply@msg.paycomonline.com",
			"notification@smartrecruiters.com" })
	void atsPlatformSenderIsAStrongSignal(String from) {
		assertThat(JobEvidence.score(email(from, "Thank you for your application", "Thanks."))).isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(strings = { "workday-pipe-subject-confirmation.eml",
			"workday-display-name-confirmation.eml", "workday-tenant-only-confirmation.eml",
			"workday-job-application-line.eml", "workday-position-listed-below.eml",
			"workday-applied-for-the-position.eml", "workday-reviewing-your-application.eml",
			"icims-position-of-confirmation.eml", "icims-application-success.eml", "icims-thank-you-from.eml",
			"icims-interest-in-title.eml", "paylocity-confirmation.eml", "adp-confirmation.eml",
			"rippling-confirmation.eml", "smartrecruiters-application-to-company.eml",
			"jobvite-application-for-title-at-company.eml", "greenhouse-pipe-subject-confirmation.eml",
			"ashby-applying-to-the-title-at-company.eml", "received-interest-in-title-at-company.eml" })
	void everyRealConfirmationFixtureIsAboutAJob(String file) {
		assertThat(JobEvidence.score(EmailFixtures.load(file))).isGreaterThanOrEqualTo(JobEvidence.REQUIRED);
	}

	@Test
	void universityAdmissionsIsStillNotAboutAJob() {
		EmailMessage admissions = email("admissions@example.edu", "Thank you for Applying to Example University",
				"We have your application for admission to Example University. Your student portal login and "
						+ "first tuition bill will arrive by email this week.");

		assertThat(JobEvidence.score(admissions)).isLessThan(JobEvidence.REQUIRED);
	}

	// Tuning round 2, addendum.

	@ParameterizedTest
	@ValueSource(strings = {
			"Thanks for applying to the Software Engineer Intern (2027 Summer U.S.) position at Contoso. Your application has been received.",
			"Thanks for applying for the Software Engineering Intern, iOS (Summer 2027) at Contoso! We've received your application.",
			"Thanks for applying to Contoso! We'll reach out to schedule an intro call and tell you how our interview process works." })
	void companyDomainConfirmationsAreAboutAJob(String body) {
		assertThat(JobEvidence.score(email("no-reply@contoso.com", "Thanks for applying", body)))
			.isGreaterThanOrEqualTo(JobEvidence.REQUIRED);
	}

	@Test
	void admissionsAndRentalsStayOut() {
		assertThat(JobEvidence.score(email("admissions@contoso.edu", "Thank you for your application",
				"Thank you for your application for admission to Contoso University. Your login information for your "
						+ "student portal is below.")))
			.isLessThan(JobEvidence.REQUIRED);
		assertThat(JobEvidence.score(email("leasing@contoso.entrata.com", "Rental application received",
				"Thank you for your rental application. All applicants/guarantors must sign the lease documents.")))
			.isLessThan(JobEvidence.REQUIRED);
	}

	private static EmailMessage email(String from, String subject, String body) {
		return new EmailMessage("<t@x>", from, null, subject, Instant.EPOCH, body);
	}

}

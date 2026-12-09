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

	private static EmailMessage email(String from, String subject, String body) {
		return new EmailMessage("<t@x>", from, null, subject, Instant.EPOCH, body);
	}

}

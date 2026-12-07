package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link RuleClassifier} over the fixture corpus, plus the guards that keep boilerplate from misfiring. */
class RuleClassifierTest {

	private final RuleClassifier classifier = new RuleClassifier();

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource({
			"greenhouse-confirmation.eml, APPLIED",
			"greenhouse-confirmation-interview-boilerplate.eml, APPLIED",
			"lever-confirmation.eml, APPLIED",
			"ashby-confirmation.eml, APPLIED",
			"workday-confirmation.eml, APPLIED",
			"linkedin-easy-apply-sent.eml, APPLIED",
			"confirmation-unfortunately-boilerplate.eml, APPLIED",
			"greenhouse-rejection-thanks-opening.eml, REJECTED",
			"lever-rejection.eml, REJECTED",
			"hackerrank-invite.eml, OA",
			"codesignal-invite.eml, OA",
			"recruiter-schedule-interview.eml, INTERVIEW",
			"offer.eml, OFFER",
			"linkedin-application-viewed.eml, IGNORE",
			"linkedin-job-alert.eml, IGNORE",
			"company-new-position-alert.eml, IGNORE",
			"linkedin-company-is-hiring.eml, IGNORE",
			"indeed-recommended-jobs.eml, IGNORE",
			"bulk-careers-digest.eml, IGNORE",
			"bulk-greenhouse-rejection.eml, REJECTED",
			"recruiter-direct-confirmation.eml, APPLIED",
			"confirmation-not-selected-boilerplate.eml, APPLIED",
			"confirmation-fraud-warning.eml, APPLIED",
			"confirmation-process-boilerplate.eml, APPLIED",
			"bulk-newsletter-interview-tips.eml, IGNORE",
			"rejection-thanks-when-reviewed.eml, REJECTED",
			"confirmation-qualified-candidates-interview.eml, APPLIED" })
	void classifiesFixture(String file, DetectedStatus status) {
		Classification result = classifier.classify(EmailFixtures.load(file));

		assertThat(result.status()).isEqualTo(status);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void rejectionWithOnlyUnfortunatelyIsBelowThreshold() {
		Classification result = classifier.classify(EmailFixtures.load("rejection-unfortunately-only.eml"));

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isLessThan(0.9);
		assertThat(result.rule()).isEqualTo("reject-weak");
	}

	@Test
	void newsletterAboutInterviewsIsUnknown() {
		Classification result = classifier.classify(EmailFixtures.load("newsletter-mentions-interview-tips.eml"));

		assertThat(result).isEqualTo(new Classification(DetectedStatus.UNKNOWN, 0.0, "none"));
	}

	@Test
	void bulkPostingWithoutPostingPhrasesIsIgnoredByTheBulkRule() {
		Classification result = classifier.classify(EmailFixtures.load("bulk-careers-digest.eml"));

		assertThat(result).isEqualTo(new Classification(DetectedStatus.IGNORE, 0.90, "ignore-bulk-posting"));
	}

	@Test
	void bulkFlagNeverOverridesAConfidentStatus() {
		Classification result = classifier.classify(EmailFixtures.load("bulk-greenhouse-rejection.eml"));

		assertThat(result.rule()).isEqualTo("reject-strong");
	}

	@Test
	void postingsAreNeverApplied() {
		for (String file : new String[] { "company-new-position-alert.eml", "linkedin-company-is-hiring.eml",
				"indeed-recommended-jobs.eml", "linkedin-job-alert.eml", "bulk-careers-digest.eml" }) {
			assertThat(classifier.classify(EmailFixtures.load(file)).status()).as(file)
				.isNotEqualTo(DetectedStatus.APPLIED);
		}
	}

	@Test
	void rulesNameTheirIds() {
		assertThat(classify("Thanks for applying", "We received it.").rule()).isEqualTo("applied-confirm");
		assertThat(classify("Update", "We have decided to move forward with other candidates.").rule())
			.isEqualTo("reject-strong");
		assertThat(classify("Offer", "We are pleased to extend you an offer.").rule()).isEqualTo("offer");
		assertThat(classify("Next steps", "Please complete the HackerRank test.").rule()).isEqualTo("oa-platform");
		assertThat(classify("Chat", "We'd like to schedule a call with you.").rule()).isEqualTo("interview-invite");
		assertThat(classify("Alert", "Your job alert for Java Developer").rule()).isEqualTo("ignore-linkedin");
		assertThat(classify("Hi", "Apply now for this role.").rule()).isEqualTo("ignore-job-posting");
	}

	@Test
	void precedenceBeatsConfidence() {
		Classification result = classify("Thank you for applying",
				"Thank you for applying. Unfortunately, we are moving on with your application no further.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isEqualTo(0.80);
	}

	@Test
	void conditionalInterviewAndOaMentionsDoNotFire() {
		assertThat(classify("Thanks for applying",
				"Thanks for applying. Our team will reach out to schedule an interview if there is a match.")
			.status()).isEqualTo(DetectedStatus.APPLIED);
		assertThat(classify("Thanks for applying",
				"Thanks for applying. Should you advance, you will receive a HackerRank assessment.").status())
			.isEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void genuineInviteWithPoliteConditionalStillFires() {
		assertThat(classify("Interview",
				"We'd love to schedule a call. Please let me know if any of these times work for you.").status())
			.isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(classify("Interview", "If you're still interested, we'd like to schedule a phone screen.")
			.status()).isEqualTo(DetectedStatus.INTERVIEW);
	}

	@Test
	void rejectionWithPoliteClosingConditionalStillFires() {
		assertThat(classify("Update",
				"We have decided to move forward with other candidates, but we'd love to keep in touch if a future role fits.")
			.status()).isEqualTo(DetectedStatus.REJECTED);
	}

	@Test
	void unfortunatelyFarFromApplicationIsNotARejection() {
		String filler = "x ".repeat(150);
		assertThat(classify("Hello", "Your application is in. " + filler + "Unfortunately it rained today.")
			.status()).isEqualTo(DetectedStatus.UNKNOWN);
	}

	@Test
	void curlyApostrophesAreNormalized() {
		assertThat(classify("Hi", "We’ve received your application.").status())
			.isEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void looksOnlyAtTheFirst5000BodyChars() {
		String body = "x ".repeat(2600) + "We have decided to move forward with other candidates.";
		assertThat(classify("Hello", body).status()).isEqualTo(DetectedStatus.UNKNOWN);
	}

	@Test
	void directNotSelectedIsStillAStrongRejection() {
		assertThat(classify("Update", "We regret to inform you that you have not been selected.").rule())
			.isEqualTo("reject-strong");
		assertThat(classify("Update", "Your application was not selected for the next round.").rule())
			.isEqualTo("reject-strong");
	}

	@Test
	void rejectionPhrasesContainingNotStillFire() {
		assertThat(classify("Update", "After review, we will not be moving forward with your application.").rule())
			.isEqualTo("reject-strong");
		assertThat(classify("Update", "We have decided not to move forward with your candidacy.").rule())
			.isEqualTo("reject-strong");
	}

	@Test
	void selectedAnotherCandidateIsARejectionNotAPosting() {
		Classification result = classify("Your application",
				"We've selected another candidate for this role. In the meantime, check out similar roles.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void offerLetterAdviceIsNotAnOffer() {
		assertThat(classify("How to negotiate your offer letter", "Five tips for your next negotiation.").status())
			.isNotEqualTo(DetectedStatus.OFFER);
		assertThat(classify("Offer", "Your offer letter is attached.").status()).isEqualTo(DetectedStatus.OFFER);
	}

	@Test
	void negatedOfferIsNotAnOffer() {
		assertThat(classify("Security", "We will never extend an offer over chat.").status())
			.isNotEqualTo(DetectedStatus.OFFER);
	}

	@Test
	void hiringEventInviteIsNotAnInterview() {
		assertThat(classifier.classify(EmailFixtures.load("careers-event-invite.eml")).status())
			.isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	@Test
	void availabilityOutsideARequestIsNotAnInterview() {
		assertThat(classify("Profile", "Please keep your availability up to date in your candidate profile.")
			.status()).isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	@Test
	void bareVendorMentionIsNotAnAssessment() {
		assertThat(classify("Tips", "Practice on HackerRank to sharpen your skills.").status())
			.isNotEqualTo(DetectedStatus.OA);
	}

	@Test
	void bulkSoftRejectionIsNotIgnored() {
		Classification result = classifier.classify(EmailFixtures.load("bulk-soft-rejection.eml"));

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
	}

	@Test
	void bulkFlagNeverOverridesAWeakStatus() {
		EmailMessage email = new EmailMessage("<t@x>", "news@example.com", null, "Update", Instant.EPOCH,
				"We reviewed your application. Unfortunately, we are filling other positions now.", true);

		assertThat(classifier.classify(email).rule()).isEqualTo("reject-weak");
	}

	@Test
	void negationBeforeARejectionDoesNotHideIt() {
		Classification notAble = classify("Update",
				"Unfortunately, we are not able to move forward with your application at this time.");
		assertThat(notAble.status()).isEqualTo(DetectedStatus.REJECTED);

		Classification noDoubt = classify("Update",
				"While there's no doubt you have great skills, we have decided to pursue other candidates.");
		assertThat(noDoubt.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(noDoubt.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void pluralCandidatesAsObjectAreNotGeneric() {
		Classification result = classify("Update", "We have decided to move forward with more qualified candidates.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "we are unable to move forward with your application.",
			"we are not able to move forward with your candidacy.",
			"at this time we are not moving forward with your application.",
			"we will not be proceeding with your application." })
	void rejectionWithoutUnfortunatelyIsNotLostToTheThankYou(String sentence) {
		Classification result = classify("Your application",
				"Thank you for applying for the Backend Engineer role. After careful review, " + sentence);

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void conditionalUnableToMoveForwardIsNotARejection() {
		assertThat(classify("Thank you for applying",
				"Thank you for applying. If we are unable to move forward with your application, we will let you know.")
			.status()).isNotEqualTo(DetectedStatus.REJECTED);
	}

	@ParameterizedTest
	@ValueSource(strings = { "We will notify you when the position has been filled.",
			"When the position has been filled, you will receive an email." })
	void positionFilledAsAFutureEventIsNotARejection(String sentence) {
		Classification result = classify("Thank you for applying", "Thank you for applying. " + sentence);

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void positionFilledAsAFactIsARejection() {
		Classification result = classify("Update", "We regret to inform you that the position has been filled.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void thoseAsASubjectWithoutWhoIsNotGeneric() {
		Classification result = classify("Update",
				"Those were difficult decisions, but we have decided to move forward with other candidates.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void highVolumeDoesNotHideAStrongRejection() {
		Classification result = classify("Update",
				"Thank you for applying. Unfortunately, given the large number of applicants, we have decided to move forward with other candidates.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	private Classification classify(String subject, String body) {
		return classifier
			.classify(new EmailMessage("<t@x>", "someone@example.com", null, subject, Instant.EPOCH, body));
	}

}

package dev.parkerlemery.tracker.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link RuleClassifier} over the fixture corpus, plus the guards that keep boilerplate from misfiring. */
class RuleClassifierTest {

	private final RuleClassifier classifier = new RuleClassifier();

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource({
			"greenhouse-confirmation-interview-boilerplate.eml, APPLIED",
			"lever-confirmation.eml, APPLIED",
			"ashby-confirmation.eml, APPLIED",
			"workday-confirmation.eml, APPLIED",
			"linkedin-easy-apply-sent.eml, APPLIED",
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
			"we will not be proceeding with your application.",
			"we cannot move forward with your application.", "we can't move forward with your candidacy.",
			"we're not moving forward with your application.",
			"we won't be able to move forward with your application.",
			"we are not in a position to move forward with your candidacy.",
			"we will be moving forward with other candidates.",
			"we are moving forward with other applicants for this role.",
			"the position has been filled." })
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
			"When the position has been filled, you will receive an email.",
			"Applications will be archived after the Backend Engineer position has been filled." })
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

	@Test
	void regretAfterCarefulConsiderationThatThePositionHasBeenFilledIsARejection() {
		Classification result = classify("Your application to Lumora",
				"Thank you for applying for the Backend Engineer role. After careful consideration, we regret to inform you that the position has been filled.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Those selected will be invited to interview.",
			"Those shortlisted will be invited to an interview.",
			"Individuals selected for the next stage will be invited to interview.",
			"Those chosen will receive an invitation to interview." })
	void applicantsInGeneralAsTheSubjectAreNotAnInvitation(String sentence) {
		Classification result = classify("Thank you for applying", "Thank you for applying. " + sentence);

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
	}

	@ParameterizedTest
	@ValueSource(strings = { "As one of our top candidates, we would like to invite you to interview for the role.",
			"You are among our top candidates, and we'd like to invite you to an interview." })
	void beingOneOfTheTopCandidatesIsStillAnInvitation(String sentence) {
		Classification result = classify("Next steps", sentence);

		assertThat(result.status()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "We cannot move forward with your application until we receive your transcript.",
			"We are unable to move forward with your application unless you complete the consent form.",
			"We will not be proceeding with your application without a signed consent form." })
	void negatedMoveForwardWithAPendingConditionIsNotAConfidentRejection(String sentence) {
		Classification result = classify("Thank you for applying", "Thank you for applying. " + sentence);

		assertThat(result.status()).isNotEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isLessThan(0.9);
	}

	/**
	 * The safety net: each rejection below is worded so that no reject rule catches it, so the "thank you for
	 * applying" opener wins as APPLIED. The rejection vocabulary still caps APPLIED below the threshold, so the email
	 * goes to review instead of silently linking as a confirmation. One case per signal family.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "We regret that we cannot offer you a place on the team.",
			"Regretfully, the team chose a different path.", "Unfortunately, the team chose a different path.",
			"The team chose to interview other candidates for this role.", "The role went to another applicant.",
			"The team felt other applicants matched the role more closely.",
			"The hiring team has not selected you for this role.", "The position was filled internally last week.",
			"The team won't move forward to the interview stage with you.",
			"We do not plan to proceed with your candidacy.", "We are no longer advancing your candidacy.",
			"The team decided not to continue with your application.",
			"We will not be moving ahead with your application.", "We have filled the role internally.",
			"The team has chosen to move ahead with candidates whose experience more closely matches the role." })
	void safetyNetSendsAnUncaughtRejectionToReview(String sentence) {
		Classification result = classify("Backend Engineer at Lumora",
				"Thank you for applying for the Backend Engineer role. " + sentence);

		assertThat(result)
			.isEqualTo(new Classification(DetectedStatus.APPLIED, 0.85, "applied-confirm+reject-signal"));
	}

	/**
	 * Confirmations holding a real rejection phrase go to review (ruling M2-R13). Ruling M2-R24 narrows it:
	 * conditional or future-tense boilerplate ("If you are not selected…", "Applicants not selected for an interview
	 * will not be contacted", "Unfortunately, due to the high volume… unable to respond") is not a rejection signal.
	 */
	@ParameterizedTest
	// confirmation-not-selected-boilerplate.eml also says "until the position has been filled", which M2-R24 does
	// not name, so it stays held.
	@ValueSource(strings = { "confirmation-real-rejection-phrase.eml", "confirmation-not-selected-boilerplate.eml" })
	void confirmationWithRejectionVocabularyGoesToReview(String file) {
		Classification result = classifier.classify(EmailFixtures.load(file));

		assertThat(result)
			.isEqualTo(new Classification(DetectedStatus.APPLIED, 0.85, "applied-confirm+reject-signal"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "greenhouse-confirmation.eml", "confirmation-unfortunately-boilerplate.eml" })
	void confirmationBoilerplateIsNotARejectionSignal(String file) {
		assertThat(classifier.classify(EmailFixtures.load(file)))
			.isEqualTo(new Classification(DetectedStatus.APPLIED, 0.95, "applied-confirm"));
	}

	@Test
	void notSelectedApplicantsWillNotBeContactedIsBoilerplate() {
		assertThat(classify("Thank you for applying",
				"We received your application for the Site Reliability Engineer position. Applicants not selected for an "
						+ "interview will not be contacted."))
			.isEqualTo(new Classification(DetectedStatus.APPLIED, 0.95, "applied-confirm"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"We wanted to let you know we received your application for Software Engineer Intern - 2027 Summer. If you are not selected for this position, keep an eye on our jobs page as we're growing and adding openings.",
			"Thank you very much for your recent application to the Software Development Co-Op - Summer 2027 position at Contoso, Inc.. We have received your resume. If you are not selected for current employment opportunities, we will keep your resume on file for future consideration.",
			"We have received your application for the Summer 2027 Intern - IT Software Engineer (2026-3752) position at Contoso Insurance. Candidates not selected for a phone interview will be notified of their status via email.",
			"We have successfully received your application. Unfortunately, due to the high volume of applications we receive we are unable to provide feedback to everyone who applies, and we appreciate your patience whilst we review.",
			"We've received your application for the 2027 Business Systems Engineer Intern role. If we're further along in the process with other applicants, or other candidates have experiences better aligned to the role, you may not hear from us right away." })
	void rulingM2R24BoilerplateConfirmationsAreConfident(String body) {
		Classification result = classify("Thank you for applying", body);

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
		assertThat(result.confidence()).isGreaterThan(0.85);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Unfortunately, we have decided not to move forward with your application.",
			"If you are not selected, that's fine. Unfortunately, we have selected other candidates.",
			"We regret to inform you that you were not selected for this position." })
	void realRejectionBesideBoilerplateIsStillCaught(String sentence) {
		Classification result = classify("Thank you for applying",
				"Thanks for applying to the Data Analyst role. " + sentence);

		assertThat(result.status() == DetectedStatus.REJECTED || result.confidence() <= 0.85).as(result.toString())
			.isTrue();
	}

	/** Plain confirmations without rejection vocabulary keep their full confidence. */
	@ParameterizedTest
	@ValueSource(strings = { "greenhouse-confirmation-interview-boilerplate.eml", "lever-confirmation.eml",
			"ashby-confirmation.eml", "workday-confirmation.eml", "linkedin-easy-apply-sent.eml",
			"recruiter-direct-confirmation.eml", "confirmation-fraud-warning.eml",
			"confirmation-process-boilerplate.eml", "confirmation-qualified-candidates-interview.eml" })
	void plainConfirmationKeepsItsConfidence(String file) {
		Classification result = classifier.classify(EmailFixtures.load(file));

		assertThat(result).isEqualTo(new Classification(DetectedStatus.APPLIED, 0.95, "applied-confirm"));
	}

	/** Ruling M2-R18: the safety net caps every winning status but REJECTED (and UNKNOWN, already 0). */
	@Test
	void safetyNetCapsEveryStatusButRejected() {
		assertThat(classify("Interview", "We regret the delay. We'd like to schedule a call with you."))
			.isEqualTo(new Classification(DetectedStatus.INTERVIEW, 0.85, "interview-invite+reject-signal"));
		assertThat(classify("Next steps", "Unfortunately the earlier link expired. Please complete the HackerRank test."))
			.isEqualTo(new Classification(DetectedStatus.OA, 0.85, "oa-platform+reject-signal"));
		assertThat(classify("Offer", "Unfortunately the start date moved. We are pleased to offer you the position."))
			.isEqualTo(new Classification(DetectedStatus.OFFER, 0.85, "offer+reject-signal"));
		assertThat(classify("Update", "Unfortunately, we have decided to move forward with other candidates."))
			.isEqualTo(new Classification(DetectedStatus.REJECTED, 0.95, "reject-strong"));
		assertThat(classifier.classify(EmailFixtures.load("rejection-unfortunately-only.eml")))
			.isEqualTo(new Classification(DetectedStatus.REJECTED, 0.80, "reject-weak"));
		assertThat(RuleClassifier.isRejectionCapped(classify("Interview", "We regret the delay. We'd like to schedule a call with you.")))
			.isTrue();
	}

	/** A rejection worded around a step (interview, assessment) is never a confident step, nor a confident rejection. */
	@ParameterizedTest
	@ValueSource(strings = { "We regret to inform you that we will not schedule an interview.",
			"We have decided not to invite you to interview for the role.",
			"Thank you for completing the coding challenge. We have chosen to pursue other applicants." })
	void rejectionWordedAroundAStepGoesToReview(String body) {
		Classification result = classify("Your application", body);

		assertThat(result.confidence()).isLessThanOrEqualTo(0.85);
		assertThat(result.status()).isNotIn(DetectedStatus.INTERVIEW);
	}

	@Test
	void completedAssessmentWithOtherApplicantsIsACappedOa() {
		assertThat(classify("Your application",
				"Thank you for completing the coding challenge. We have chosen to pursue other applicants."))
			.isEqualTo(new Classification(DetectedStatus.OA, 0.85, "oa-platform+reject-signal"));
	}

	@Test
	void negatedInvitationDoesNotFire() {
		assertThat(classify("Update", "We will not schedule an interview at this time.").status())
			.isNotEqualTo(DetectedStatus.INTERVIEW);
		assertThat(classify("Update", "We won't invite you to interview.").status())
			.isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	/** A negated invitation is skipped by the rule, and it is rejection wording: the safety net caps the winner. */
	@ParameterizedTest
	@ValueSource(strings = { "Thank you for applying. We won't be inviting you to an interview.",
			"Thank you for applying. We will not be scheduling an interview for this role." })
	void negatedInvitationIsARejectionSignal(String body) {
		Classification result = classify("Your application", body);

		assertThat(result.confidence()).isLessThanOrEqualTo(0.85);
		assertThat(result.status()).isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	@Test
	void notProgressingYourCandidacyIsARejectionSignal() {
		Classification result = classify("Your assessment",
				"Thank you for completing the assessment. Unfortunately your results did not meet the bar, so we won't be progressing your candidacy.");

		assertThat(result.status() == DetectedStatus.REJECTED || result.confidence() <= 0.85).as(result.toString())
			.isTrue();
		assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<t@x>", "a@b.example", null, "Update",
				Instant.EPOCH, "We are not progressing your application."))).isTrue();
	}

	@Test
	void unnegatedInvitationsKeepTheirConfidence() {
		assertThat(classify("Interview", "Please schedule an interview, no later than Friday."))
			.isEqualTo(new Classification(DetectedStatus.INTERVIEW, 0.92, "interview-invite"));
		assertThat(classify("Interview", "No worries about the delay! We'd like to schedule a call."))
			.isEqualTo(new Classification(DetectedStatus.INTERVIEW, 0.92, "interview-invite"));
	}

	/** "Pleased to offer you" needs an employment object to be an offer. */
	@ParameterizedTest
	@ValueSource(strings = { "We are pleased to offer you an interview for the Backend Engineer role.",
			"We are pleased to offer you the opportunity to complete our online assessment.",
			"We are pleased to offer you a place in our talent community." })
	void pleasedToOfferSomethingElseIsNotAnOffer(String body) {
		assertThat(classify("Lumora", body).status()).isNotEqualTo(DetectedStatus.OFFER);
	}

	@ParameterizedTest
	@ValueSource(strings = { "I'm pleased to offer you the position of Software Engineer.",
			"We are pleased to offer you the Software Engineer position.",
			"We are pleased to offer you a full-time position on the Platform team.",
			"We are pleased to offer you employment with Lumora.", "We are pleased to offer you the role." })
	void pleasedToOfferAJobIsAnOffer(String body) {
		assertThat(classify("Lumora", body))
			.isEqualTo(new Classification(DetectedStatus.OFFER, 0.95, "offer"));
	}

	/** "Candidates whose…" as applicants in general (confirmation boilerplate) is not rejection vocabulary. */
	@ParameterizedTest
	@ValueSource(strings = { "Candidates whose experience matches the role will be contacted.",
			"Only candidates whose skills match our needs will be contacted.",
			"We will reach out to candidates whose background fits the role." })
	void candidatesWhoseInConfirmationBoilerplateKeepsItsConfidence(String sentence) {
		assertThat(classify("Thank you for applying", "Thank you for applying to Lumora. " + sentence))
			.isEqualTo(new Classification(DetectedStatus.APPLIED, 0.95, "applied-confirm"));
	}

	@Test
	void decidedRejectionWithALaterUnlessIsStillARejection() {
		Classification result = classify("Update from Lumora",
				"Hi Parker, we will not be moving forward with your application at this time, though we will keep your resume on file unless you tell us otherwise. Check out similar roles on our careers page.");

		assertThat(result.status()).isEqualTo(DetectedStatus.REJECTED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	/** Ruling M2-R14: an uncaught rejection that also reads like a posting is held for review, not dismissed. */
	@Test
	void safetyNetSendsAnUncaughtRejectionThatLooksLikeAPostingToReview() {
		assertThat(classify("Backend Engineer at Lumora",
				"Thank you for your time. The team chose another applicant. In the meantime, apply now for similar roles."))
			.isEqualTo(new Classification(DetectedStatus.IGNORE, 0.85, "ignore-job-posting+reject-signal"));

		EmailMessage bulk = new EmailMessage("<t@x>", "news@example.com", null, "Lumora update", Instant.EPOCH,
				"We regret to share that the team went another way. See open jobs on our site.", true);
		assertThat(classifier.classify(bulk))
			.isEqualTo(new Classification(DetectedStatus.IGNORE, 0.85, "ignore-bulk-posting+reject-signal"));
	}

	/** Postings and alerts without rejection vocabulary keep their confident IGNORE. */
	@ParameterizedTest
	@ValueSource(strings = { "linkedin-application-viewed.eml", "linkedin-job-alert.eml",
			"company-new-position-alert.eml", "linkedin-company-is-hiring.eml", "indeed-recommended-jobs.eml",
			"bulk-careers-digest.eml", "bulk-newsletter-interview-tips.eml" })
	void plainIgnoreKeepsItsConfidence(String file) {
		Classification result = classifier.classify(EmailFixtures.load(file));

		assertThat(result.status()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
		assertThat(result.rule()).doesNotEndWith("+reject-signal");
	}

	/** Ruling: "stand out from other applicants" is exempt only when its sentence has no negation before it. */
	@Test
	void negatedStandOutFromOtherApplicantsIsARejectionSignal() {
		String body = "Thank you for applying for the Backend Engineer role. While your background is impressive, "
				+ "your profile did not stand out from other applicants for this role.";

		assertThat(classify("Your application", body).confidence()).isLessThanOrEqualTo(0.85);
		assertThat(classify("Your application", body + " Apply now for similar roles.").confidence())
			.isLessThanOrEqualTo(0.85);
	}

	@Test
	void negatedStandOutAcrossWrappedWhitespaceIsARejectionSignal() {
		assertThat(classify("Your application",
				"Thank you for applying. Your profile didn't stand\n  out   from\nother applicants.")
			.confidence()).isLessThanOrEqualTo(0.85);
		assertThat(classify("Your application",
				"Thank you for applying. Your profile no longer stands out. It will never stand out from other applicants.")
			.confidence()).isLessThanOrEqualTo(0.85);
	}

	@Test
	void stockStandOutFromOtherApplicantsStaysExempt() {
		assertThat(classifier.classify(EmailFixtures.load("indeed-recommended-jobs.eml")))
			.isEqualTo(new Classification(DetectedStatus.IGNORE, 0.92, "ignore-job-posting"));
		assertThat(classify("New jobs", "Not sure where to start? Apply now and stand\nout  from other applicants."))
			.isEqualTo(new Classification(DetectedStatus.IGNORE, 0.92, "ignore-job-posting"));
	}

	@Test
	void onlyOneOfTheShortlistedCandidatesIsNotAnInvitation() {
		Classification result = classify("Thank you for applying",
				"Thank you for applying. Only one of the shortlisted candidates will be invited to interview.");

		assertThat(result.status()).isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	/** Real confirmation layouts from the first inbox backfill, anonymized. */
	@ParameterizedTest
	@ValueSource(strings = { "workday-pipe-subject-confirmation.eml", "workday-display-name-confirmation.eml",
			"workday-tenant-only-confirmation.eml", "workday-job-application-line.eml",
			"workday-position-listed-below.eml", "workday-applied-for-the-position.eml",
			"workday-reviewing-your-application.eml", "icims-position-of-confirmation.eml",
			"icims-application-success.eml", "icims-thank-you-from.eml", "icims-interest-in-title.eml",
			"paylocity-confirmation.eml", "adp-confirmation.eml", "rippling-confirmation.eml",
			"smartrecruiters-application-to-company.eml", "jobvite-application-for-title-at-company.eml",
			"greenhouse-pipe-subject-confirmation.eml", "ashby-applying-to-the-title-at-company.eml",
			"received-interest-in-title-at-company.eml" })
	void realConfirmationLayoutsAreApplied(String file) {
		Classification result = classifier.classify(EmailFixtures.load(file));

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "Application Received - Thank You! | Thank you for expressing an interest in a career at Contoso.",
			"Application Success: Data Analyst (Summer 2027) | We will look at your resume soon.",
			"We are reviewing your application for Data Analyst | Our team will be in touch.",
			"Thank You from Contoso® - Data Analyst, Summer 2027 Application | We will review your resume.",
			"Thank You for your interest in Summer 2027 - Embedded Software Intern at Contoso! | We have your information.",
			"Thank you in your interest in Data Engineer Intern - Summer 2027 | We will look at it soon." })
	void missedConfirmationWordingIsApplied(String subject, String body) {
		Classification result = classify(subject, body);

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void interestInACompanyAloneIsNotAConfirmation() {
		// Rejections often open this way; only a job title in the subject makes it a confirmation.
		assertThat(classify("Thanks for your interest in Contoso", "We appreciate the time you took.").status())
			.isNotEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void startedApplicationIsNotASubmission() {
		Classification result = classifier.classify(EmailFixtures.load("icims-started-application.eml"));

		assertThat(result.status()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Interview Invitation for Summer 2027 Analytics Intern at Contoso | Please choose a slot for a first conversation.",
			"Technical Interview - Pat Example | See you on 3/04 at 2:00 PM.",
			"Re: Technical Interview | Sounds good, see you then.",
			"Phone Interview with Contoso- Data Solutions Intern | Which afternoons work for you?",
			"Contoso Teams interview (Jordan, Recruiting Specialist) - Pat Example | Meeting link below.",
			"Confirmed: Contoso Teams interview (Jordan, Recruiting Specialist) | See you then." })
	void interviewSubjectsAreInterviews(String subject, String body) {
		Classification result = classify(subject, body);

		assertThat(result.status()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "5 Phone Interview Tips | Read our guide before the big day.",
			"How to ace your technical interview | Practice makes perfect.",
			"Ready for your interview? | Your practice interview is waiting on your dashboard.",
			"Your Agentic Interview is still waiting | Your interview is still waiting on your dashboard, so sign in today." })
	void interviewMarketingIsNotAnInterview(String subject, String body) {
		assertThat(classify(subject, body).status()).isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	@Test
	void aiInterviewMarketingIsIgnored() {
		assertThat(classify("Your Agentic Interview is still waiting",
				"Your interview is still waiting on your dashboard, so sign in today.").status())
			.isEqualTo(DetectedStatus.IGNORE);
	}

	@Test
	void interviewSubjectNeverHidesARejection() {
		Classification strong = classify("Technical Interview - Update",
				"Thank you for your time. We will not be moving forward with your application.");
		assertThat(strong.status()).isEqualTo(DetectedStatus.REJECTED);

		Classification capped = classify("Phone Interview with Contoso",
				"Unfortunately the hiring manager is out this week, so we will reach out with a new date.");
		assertThat(capped.status()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(capped.confidence()).isLessThan(0.9);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Verify your candidate account | Confirm your address to finish creating your candidate account.",
			"Reset your password | Use the link below to choose a new password.",
			"Reset your password for your candidate account | Use the link below.",
			"One-Time Password for Candidate Account Verification | Your passcode for account verification is 123456.",
			"Applicant Privacy Notice | How we use the data you give us." })
	void accountAdminIsIgnored(String subject, String body) {
		Classification result = classify(subject, body);

		assertThat(result.status()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void atsNurtureNewsletterIsIgnored() {
		Classification result = classifier.classify(new EmailMessage("<t@x>", "contoso@nurture.icims.com",
				"Contoso Talent Acquisition", "Contoso - Digital Talent Newsletter", Instant.EPOCH,
				"Here is what our engineers have been building this month."));

		assertThat(result.status()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void ignoreForNoiseNeverHidesRejectionWording() {
		Classification account = classify("Verify your candidate account",
				"Unfortunately, we are unable to consider your application at this time.");
		assertThat(account.confidence()).isLessThan(0.9);

		Classification nurture = classifier.classify(new EmailMessage("<t@x>", "contoso@nurture.icims.com",
				"Contoso Talent Acquisition", "Update", Instant.EPOCH,
				"We regret to inform you that the role has been filled."));
		assertThat(nurture.status() == DetectedStatus.REJECTED || nurture.confidence() < 0.9).isTrue();
	}

	// Fix round 1.

	@Test
	void accountWordingInTheBodyNeverIgnoresStatusMail() {
		assertThat(classify("Update on your application", "Reset your password here to see your application status.")
			.status()).isNotEqualTo(DetectedStatus.IGNORE);
		assertThat(classify("Next steps with Contoso", "Please note: we will never ask for your verification code.")
			.status()).isNotEqualTo(DetectedStatus.IGNORE);
	}

	@Test
	void talentCommunityInterestIsNotApplied() {
		assertThat(classify("Thanks for your interest in Software Engineering opportunities at Contoso",
				"Join our talent community to hear about new openings.").status())
			.isNotEqualTo(DetectedStatus.APPLIED);
		assertThat(classify("Thank you for your interest in Contoso internships",
				"Join our talent community.").status()).isNotEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void nurtureSenderIsNeverApplied() {
		Classification result = classifier.classify(new EmailMessage("<t@x>", "contoso@nurture.icims.com",
				"Contoso Talent Acquisition", "Thank you for applying to our talent community", Instant.EPOCH,
				"Thank you for applying. We will share new roles with you."));

		assertThat(result.status()).isNotEqualTo(DetectedStatus.APPLIED);
	}

	@Test
	void differentDirectionCapsAConfirmation() {
		Classification result = classify("Thank you for your interest in the Data Analyst Intern role at Contoso",
				"Thank you for applying. After review, we have decided to go in a different direction.");

		assertThat(result.status()).isNotEqualTo(DetectedStatus.UNKNOWN);
		assertThat(result.confidence()).isLessThan(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Our team has extended an offer to another candidate.",
			"We have selected other candidates for the next round.",
			"We offered the position to someone else.", "We are going in a different direction." })
	void rulingM2R20WordingIsARejectionSignal(String sentence) {
		assertThat(RuleClassifier.hasRejectionSignal(
				new EmailMessage("<t@x>", "a@contoso.example", null, "Update", Instant.EPOCH, sentence)))
			.isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Free mock technical interview for students", "Phone interview with Contoso cancelled",
			"Technical interview feedback", "Phone interview update", "Technical interview webinar",
			"Video interview workshop", "Phone interview outcome", "Technical interview decision" })
	void interviewSubjectsThatAreNotInvitations(String subject) {
		assertThat(classify(subject, "Details inside.").status()).isNotEqualTo(DetectedStatus.INTERVIEW);
	}

	// Tuning round 2.

	@Test
	void skillsAssessmentInviteIsOaEvenInBulk() {
		Classification result = classifier.classify(EmailFixtures.load("assessment-invite-skills.eml"));

		assertThat(result.status()).isEqualTo(DetectedStatus.OA);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void assessmentFollowUpsAreNotIgnored() {
		Classification followUp = classifier.classify(new EmailMessage("<t@x>", "careers@contoso.com",
				"Contoso Human Resources", "Contoso - Skills Assessment Follow Up", Instant.EPOCH,
				"Hi Sam,\n\nThis is a reminder to please schedule your skills assessments here within the next two business days.",
				true));
		Classification stillInterested = classifier.classify(new EmailMessage("<t@x>", "careers@contoso.com",
				"Contoso Human Resources", "Contoso - Following up on your application", Instant.EPOCH,
				"Hi Sam,\n\nIt looks like you were unable to complete your assessments. Are you still interested in being "
						+ "considered for the Software Developer Intern - Summer 2027 team? If so, please complete these "
						+ "assessments this week.",
				true));

		assertThat(followUp.status()).isEqualTo(DetectedStatus.OA);
		assertThat(stillInterested.status()).isEqualTo(DetectedStatus.OA);
	}

	@Test
	void resumeSubmissionConfirmationIsApplied() {
		Classification result = classifier.classify(EmailFixtures.load("workday-resume-submission.eml"));

		assertThat(result).isEqualTo(new Classification(DetectedStatus.APPLIED, 0.95, "applied-confirm"));
	}

	@Test
	void otherCandidatesThatMoreCloselyMatchIsARejectionThatBeatsIgnore() {
		assertThat(classifier.classify(EmailFixtures.load("rejection-closer-match-talent-community.eml")))
			.isEqualTo(new Classification(DetectedStatus.REJECTED, 0.95, "reject-strong"));
		assertThat(classify("Thanks for your interest in Contoso, Inc.",
				"After careful consideration, we have determined that there are other candidates that more closely "
						+ "match our requirements at this time.")
			.status()).isEqualTo(DetectedStatus.REJECTED);
	}

	@ParameterizedTest
	@ValueSource(strings = { "We have selected other candidates for this position to move forward with the interview process.",
			"We will not be progressing your application to the next stage.",
			"At this time we are not moving forward with your application on this particular position.",
			"Unfortunately, we have decided not to proceed with your candidacy." })
	void realRejectionsStayRejected(String sentence) {
		Classification result = classify("Your application to Contoso",
				"Thank you for applying for the Software Engineer Intern role. " + sentence);

		assertThat(result.status() == DetectedStatus.REJECTED || result.confidence() <= 0.85).as(result.toString())
			.isTrue();
	}

	// Tuning round 2, addendum.

	@Test
	void namedAssessmentToCompleteIsOa() {
		Classification result = classify("Action Required: Complete Your Contoso Assessment",
				"Hi Sam,\n\nThe next step in the Contoso hiring process is a Rembrandt Personality Assessment. Please "
						+ "complete the assessment within 3 business days.");

		assertThat(result.status()).isEqualTo(DetectedStatus.OA);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void hackerRankInviteNounsAreNotARejectionSignal() {
		assertThat(classifier.classify(EmailFixtures.load("hackerrank-invite-noun-wording.eml")))
			.isEqualTo(new Classification(DetectedStatus.OA, 0.95, "oa-platform"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "We are not progressing your application.",
			"We will not be inviting you to the next round.", "We won't invite you to interview." })
	void stepVerbsStillSignalARejection(String sentence) {
		assertThat(RuleClassifier.hasRejectionSignal(
				new EmailMessage("<t@x>", "a@contoso.example", null, "Update", Instant.EPOCH, sentence)))
			.isTrue();
	}

	@Test
	void assessmentReceiptIsIgnored() {
		Classification result = classifier.classify(new EmailMessage("<t@x>", "noreply@rembrandtadvantage.com", null,
				"Assessment Completed - Confirmation Code Enclosed", Instant.EPOCH,
				"Thank you for completing the assessment. Your confirmation code is 48213."));

		assertThat(result.status()).isEqualTo(DetectedStatus.IGNORE);
		assertThat(result.confidence()).isGreaterThanOrEqualTo(0.9);
	}

	@Test
	void offerToAnotherCandidateIsARejectionThatBeatsIgnore() {
		assertThat(classifier.classify(EmailFixtures.load("lever-offer-to-another-candidate.eml")))
			.isEqualTo(new Classification(DetectedStatus.REJECTED, 0.95, "reject-strong"));
	}

	@Test
	void htmlEntitiesAreDecoded() {
		assertThat(RuleClassifier.normalize("for the&nbsp;Machine Learning Intern&nbsp;role at A&amp;B"))
			.isEqualTo("for the Machine Learning Intern role at A&B");
	}

	// Tuning round 2, review fix round.

	@ParameterizedTest
	@ValueSource(strings = { "we are unable to offer you an interview at this time.",
			"we are unable to offer you a position.", "we cannot offer you a role on the team.",
			"we are unable to provide you with an interview opportunity.",
			"we are unable to give your application further consideration." })
	void highVolumeCarveOutCoversOnlyFeedbackAndReplies(String clause) {
		Classification result = classify("Thank you for applying",
				"Thank you for applying to the Data Analyst Intern position. Unfortunately, due to the high volume of "
						+ "applications, " + clause);

		assertThat(result.status() == DetectedStatus.REJECTED || result.confidence() <= 0.85).as(result.toString())
			.isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Thank you for applying. If you are not selected you will hear from us — at this time we have decided to pursue other candidates.",
			"Thank you for applying. If you are not selected you will hear from us; at this time we have chosen other applicants.",
			"Thank you for applying. Should you not be selected, we will keep your resume on file, and regrettably you have not been chosen this time.",
			"Thank you for applying. Applicants not selected will be notified, and we regret to tell you the role is closed.",
			"Thank you for applying. If you are not selected, we will keep your resume on file.Unfortunately we have filled the role." })
	void rejectionClauseAfterBoilerplateIsStillASignal(String body) {
		Classification result = classify("Thank you for applying", body);

		assertThat(result.status() == DetectedStatus.REJECTED || result.confidence() <= 0.85).as(result.toString())
			.isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Thank you for applying to the Data Analyst position. After review, we won't be extending an invite to interview.",
			"Thank you for applying to the Data Analyst position. We will not be sending an invite for the next round." })
	void articleBeforeInviteIsStillAStep(String body) {
		assertThat(classify("Thank you for applying", body).confidence()).isLessThanOrEqualTo(0.85);
	}

	@Test
	void assessmentMarketingIsNotOa() {
		Classification linkedIn = classifier.classify(new EmailMessage("<t@x>", "messages-noreply@linkedin.com",
				"LinkedIn", "Take a skills assessment to stand out to recruiters", Instant.EPOCH,
				"Show what you know. Complete the Python skills assessment to stand out. Jobs at Contoso are hiring."));
		Classification indeed = classifier.classify(new EmailMessage("<t@x>", "alert@indeed.com", "Indeed",
				"Complete your skills assessment", Instant.EPOCH,
				"Complete your skills assessment today. Employers like Contoso value skills."));
		Classification careers = classifier.classify(new EmailMessage("<t@x>", "careers@contoso.com", "Contoso Careers",
				"Inside Contoso hiring", Instant.EPOCH,
				"Learn how our skills assessments work and how we interview interns."));

		assertThat(linkedIn.status()).isNotEqualTo(DetectedStatus.OA);
		assertThat(indeed.status()).isNotEqualTo(DetectedStatus.OA);
		assertThat(careers.status()).isNotEqualTo(DetectedStatus.OA);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"Interested in a Data Engineer role at Contoso? | We'd love to schedule a call about the Data Engineer Intern position at Contoso. Would you be interested in interviewing?",
			"Contoso Virtual Career Fair: Interview tips | Hi Sam, We would like to invite you to our interview workshop for interns next week.",
			"Technical Interview with Contoso - Software Engineer Intern prep | Practice with an online assessment before the day." })
	void outreachAndEventsAreNotInterviewsOrAssessments(String subject, String body) {
		Classification result = classify(subject, body);

		// Review fix round 2: held for review (below the threshold), not demoted to another status.
		assertThat(result.status() != DetectedStatus.INTERVIEW && result.status() != DetectedStatus.OA
				|| result.confidence() < 0.9).as(result.toString()).isTrue();
	}

	// Tuning round 2, review fix round 2.

	@Test
	void realInviteMentioningAnEventIsHeldNotLost() {
		Classification phone = classifier.classify(new EmailMessage("<t@x>", "recruiting@contoso.com", null,
				"Next steps for the Data Analyst Intern role", Instant.EPOCH,
				"Hi Sam, thank you for applying to the Data Analyst Intern position. We'd like to schedule a 30-minute "
						+ "phone interview next week. Please share your availability. P.S. Join our upcoming webinar on life at Contoso."));
		Classification assessment = classify("Your Contoso assessment",
				"Hi Sam, thank you for applying. Please complete the HackerRank assessment within 5 days. Tip: our Coding "
						+ "Workshop recording is linked below.");
		Classification fair = classify("Interview invitation",
				"Hi Sam, great meeting you at the career fair! We'd like to invite you to interview for the Data Analyst "
						+ "Intern role at Contoso. Contoso is hiring - see our open roles.");

		assertThat(phone.status()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(phone.confidence()).isLessThan(0.9);
		assertThat(assessment.status()).isEqualTo(DetectedStatus.OA);
		assertThat(assessment.confidence()).isLessThan(0.9);
		assertThat(fair.status()).isEqualTo(DetectedStatus.INTERVIEW);
		assertThat(fair.confidence()).isLessThan(0.9);
	}

	@ParameterizedTest
	@ValueSource(strings = { "We have received your application and assessment.",
			"Our team will review your resume and assessment responses.",
			"Your assessment has been received and is being reviewed." })
	void confirmationMentioningAnAssessmentIsApplied(String sentence) {
		Classification result = classify("Thank you for applying",
				"Thank you for applying to the Data Analyst position at Contoso. " + sentence);

		assertThat(result.status()).isEqualTo(DetectedStatus.APPLIED);
	}

	private Classification classify(String subject, String body) {
		return classifier
			.classify(new EmailMessage("<t@x>", "someone@example.com", null, subject, Instant.EPOCH, body));
	}

	@Test
	void hasRejectionSignalIsTheSafetyNetsCheck() {
		org.assertj.core.api.Assertions.assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<a@m>",
				"x@acme.example", null, "Update", java.time.Instant.parse("2026-12-02T10:00:00Z"),
				"Unfortunately, the role was filled before we could reach you.", false)))
			.isTrue();
		org.assertj.core.api.Assertions.assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<b@m>",
				"x@acme.example", null, "Weekend", java.time.Instant.parse("2026-12-02T10:00:00Z"),
				"Hi, are you free on Saturday?", false)))
			.isFalse();
	}


	@Test
	void closeSecondIsARejectionButAnotherRoleAloneIsNot() {
		assertThat(classify("Update", "We got really good feedback on you, but unfortunately you were close second but "
				+ "there is another role we would like to consider you for.").status())
			.isEqualTo(DetectedStatus.REJECTED);
		assertThat(classify("Update", "There is another role we would like to consider you for.").status())
			.isNotEqualTo(DetectedStatus.REJECTED);
	}

	@Test
	void ownerLiveMissesAreConfidentRejections() {
		for (String[] mail : List.of(
				new String[] { "Update", "After reviewing your application, we've decided not to move forward at this time." },
				new String[] { "Contoso | Application Update | R26560 2027 Summer Internship - Software Engineering",
						"Dear Sam, we regret to inform you that you are not among those selected for further "
								+ "consideration. However, we do encourage you to apply to other openings at Contoso." },
				new String[] { "Update", "These positions are now closed, so your applications will not be progressing further." })) {
			Classification result = classify(mail[0], mail[1]);
			assertThat(result.status()).as(mail[1]).isEqualTo(DetectedStatus.REJECTED);
			assertThat(result.confidence()).as(mail[1]).isGreaterThanOrEqualTo(RuleClassifier.CONFIDENT);
		}
	}

	@Test
	void rejectionSignalCoversClosedPositionsButNotSecondRoundInterviews() {
		assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<c@m>", "x@acme.example", null, "Update",
				Instant.EPOCH, "These positions are now closed.", false))).isTrue();
		assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<d@m>", "x@acme.example", null, "Update",
				Instant.EPOCH, "You were not among those chosen for this role.", false)))
			.isTrue();
		assertThat(RuleClassifier.hasRejectionSignal(new EmailMessage("<e@m>", "x@acme.example", null, "Schedule",
				Instant.EPOCH, "Reminder: we will close second-round interviews Friday.", false))).isFalse();
	}

}

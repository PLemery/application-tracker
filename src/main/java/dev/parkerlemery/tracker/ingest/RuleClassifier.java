package dev.parkerlemery.tracker.ingest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Classifies an email with an ordered list of phrase rules over its subject and the start of its body.
 * Precedence decides between statuses ({@code REJECTED > OFFER > INTERVIEW > OA > APPLIED > IGNORE}), then
 * confidence within the winning status. Rules for phrases that also turn up in boilerplate ("if there's a match,
 * we'll reach out to schedule an interview", "unfortunately we can't respond to every applicant") skip a match
 * whose sentence is conditional or generic.
 * <p>
 * A safety net sits on top of the rules: when any status but REJECTED wins (APPLIED, OA, INTERVIEW, OFFER, IGNORE)
 * and the email contains any rejection vocabulary ("regret", "other candidates", "not selected", "won't move
 * forward"…), its confidence is capped below the threshold so the email goes to review. A rejection worded in a way
 * no reject rule knows is then never silently recorded as a confirmation or a step ("we will not schedule an
 * interview"), nor dismissed as a posting.
 */
@Component
public class RuleClassifier implements EmailClassifier {

	static final int BODY_CHARS = 5000;

	private static final List<DetectedStatus> PRECEDENCE = List.of(DetectedStatus.REJECTED, DetectedStatus.OFFER,
			DetectedStatus.INTERVIEW, DetectedStatus.OA, DetectedStatus.APPLIED, DetectedStatus.IGNORE);

	static final double CONFIDENT = 0.9;

	private static final Classification BULK_POSTING = new Classification(DetectedStatus.IGNORE, 0.90,
			"ignore-bulk-posting");

	/** An ATS's marketing sender ("contoso@nurture.icims.com"): talent newsletters, never about an application. */
	private static final List<String> NURTURE_SENDERS = List.of("nurture.icims.com");

	/** Job boards and career networks: their assessment mail is marketing, never an employer's assessment. */
	private static final List<String> JOB_SITE_SENDERS = List.of("linkedin.com", "indeed.com", "indeedemail.com",
			"ziprecruiter.com", "glassdoor.com", "joinhandshake.com", "handshake.com", "wayup.com");

	/** A step's confidence when the email also reads as outreach, an event or prep: below {@link #CONFIDENT}. */
	static final double OUTREACH_CAP = 0.85;

	/** Cold outreach, events and prep material: an interview or assessment step in such an email is held. */
	private static final Pattern OUTREACH_OR_EVENT = compile("\\bwould you be interested\\b|\\bworkshops?\\b"
			+ "|\\bwebinars?\\b|\\bcareer fairs?\\b|\\binterview prep\\b|\\bprep (?:session|call|guide|course)s?\\b"
			+ "|\\bprep\\b(?=\\h*(?:\\n|\\z|[:|-]))");

	private static final Classification NURTURE = new Classification(DetectedStatus.IGNORE, 0.92,
			"ignore-ats-nurture");

	/** A capped status's confidence when the email also contains rejection vocabulary: below {@link #CONFIDENT}. */
	static final double REJECTION_SIGNAL_CAP = 0.85;

	/**
	 * The statuses that would silently lose a rejection the rules missed (linked as a confirmation, recorded as a step,
	 * or dismissed): every status but REJECTED itself and UNKNOWN (which never acts). Ruling M2-R18.
	 */
	private static final Set<DetectedStatus> CAPPED_STATUSES = EnumSet
		.complementOf(EnumSet.of(DetectedStatus.REJECTED, DetectedStatus.UNKNOWN));

	private static final String CAPPED_SUFFIX = "+reject-signal";

	/**
	 * Rejection vocabulary, checked anywhere in the subject and body with no guards. It never decides a status; it only
	 * keeps every other status from being confident. "Other applicants" and "candidates whose" are checked separately
	 * ({@link #OTHER_APPLICANTS}, {@link #CANDIDATES_WHOSE}).
	 */
	private static final Pattern REJECTION_SIGNAL = compile("\\bregret(?:s|ful|fully|tably|table)?\\b|\\bunfortunately\\b"
			+ "|\\bnot (?:been )?selected\\b"
			+ "|\\b(?:position|role|opening|vacancy) (?:has been|have been|was|is) (?:now )?filled\\b"
			+ "|\\bfilled the (?:position|role)\\b"
			+ "|\\bdecided not to\\b|\\b(?:will not|won't) be (?:moving|proceeding|advancing|continuing)\\b"
			// Ruling M2-R20.
			+ "|\\bdifferent direction\\b|\\bextended an offer to (?:another|a different) (?:candidate|applicant)\\b"
			+ "|\\bselected other candidates\\b|\\boffered the (?:position|role|job) to someone else\\b"
			// "you were a close second" (follow-up case 3), never "we will close second-round interviews".
			+ "|\\b(?:a|the|were|was|are) close second\\b(?![-\\w])"
			+ "|\\b(?:position|role|opening)s? (?:is|are|has been|have been) (?:now )?closed\\b"
			+ "|\\bnot among (?:those|the (?:candidates|applicants)) (?:selected|chosen)\\b"
			// A rejection inside a logistics-shaped reply ("Thanks for reaching out, we hired someone else").
			+ "|\\b(?:go(?:ing)? with|went with|chose|chosen|selected|hired|offered (?:it|the (?:role|position|job)) to) someone else\\b|\\b(?:position|role|opening)s? (?:was|were) (?:closed|filled)\\b"
			+ "|\\bmoved? forward with (?:another|other|a different)\\b|\\bhired (?:someone|another)\\b");

	/**
	 * Rejection vocabulary too, except in stock job-alert wording ("apply now and stand out from other applicants"):
	 * see {@link #STAND_OUT_BEFORE}.
	 */
	private static final Pattern OTHER_APPLICANTS = compile(
			"\\b(?:other|another|different|stronger) (?:candidates?|applicants?)\\b");

	/**
	 * "…move ahead with candidates whose experience more closely matches": rejection vocabulary, except as applicants
	 * in general in confirmation boilerplate, as the sentence's subject ("Candidates whose experience matches will be
	 * contacted", see {@link #GENERIC_SUBJECT}) or after a promise to contact ({@link #CONTACT_BEFORE}).
	 */
	private static final Pattern CANDIDATES_WHOSE = compile("\\bcandidates whose\\b");

	/** Before {@link #CANDIDATES_WHOSE} in its sentence, these make it confirmation boilerplate. */
	private static final Pattern CONTACT_BEFORE = compile(
			"\\b(?:contact|contacted|reach out|notify|notified|invite|invited)\\b");

	/**
	 * Directly before {@link #OTHER_APPLICANTS}, this makes it stock wording, unless the sentence negates "stand out"
	 * ({@link #STAND_OUT_NEGATION}): "your profile did not stand out from other applicants" is a rejection.
	 */
	private static final Pattern STAND_OUT_BEFORE = compile("\\bstand out from \\z");

	private static final Pattern STAND_OUT_NEGATION = compile("\\b(?:not|never|no longer)\\b|n't\\b");

	/** Progress words that are a rejection signal when their sentence also holds a {@link #NEGATOR}. */
	private static final Pattern FORWARD = compile(
			"\\b(?:(?:move|moves|moved|moving|go|going) (?:forward|ahead)|proceed(?:s|ed|ing)?|advanc(?:e|es|ed|ing)|progress(?:es|ed|ing)?)\\b");

	/**
	 * Invitation verbs that are a rejection signal when a {@link #NEGATOR} comes before them in their sentence ("we
	 * won't be inviting you to an interview"): the invitation rules skip such a match, and the safety net must not.
	 */
	private static final Pattern INVITE_VERB = compile("\\b(?:invit(?:e|es|ed|ing)|schedul(?:e|es|ed|ing))\\b");

	/**
	 * Directly before an {@link #INVITE_VERB} or a "progress" {@link #FORWARD}, a determiner makes it a noun ("do not
	 * share this invite link", "your progress will not be saved"): not a step, so not a rejection signal. Never
	 * "a/an/the": "we won't be extending an invite to interview" is a rejection.
	 */
	private static final Pattern NOUN_BEFORE = compile("\\b(?:this|your|that|my|their|test)\\s+\\z");

	private static final Pattern NEGATOR = compile("\\b(?:not|no|never|unable|cannot)\\b|n't\\b");

	/** Words that make a bulk email look like a posting or careers newsletter. */
	private static final Pattern BULK_WORDS = compile("\\b(?:apply|jobs|positions|openings|hiring)\\b");

	/**
	 * Directly after a negated step, these make it a pending condition rather than a decision ("we cannot move forward
	 * with your application until…"). Later in the sentence they belong to another clause ("…, though we will keep
	 * your resume on file unless…").
	 */
	private static final String PENDING_CONDITION = "\\A[\\s,]*(?:until|unless|without)\\b";

	private static final List<Rule> RULES = List.of(
			new Rule("reject-strong", DetectedStatus.REJECTED, 0.95, Guard.STRONG_REJECTION, List.of(
					phrase("decided to (?:move forward|proceed|pursue|go)(?: with)? (?:other|another|(?:more|better|stronger|different)(?: \\w+)?) (?:candidates?|applicants?)"),
					// A pending condition after a negated step ("…until we receive your transcript") is not a decision.
					phrase("(?:will not|won't|not to) (?:be )?(?:moving|move) forward with your (?:application|candidacy)",
							null, PENDING_CONDITION),
					phrase("(?:\\b(?:cannot|can not|unable to|not able to|not in a position to|aren't|isn't|will not be able to|won't be able to)|n't|\\b(?:are|is|am) not|'re not|'s not) (?:move|moving|going to move) forward with your (?:application|candidacy)\\b",
							null, PENDING_CONDITION),
					phrase("\\b(?:will not|won't|are not|is not) (?:be )?proceed(?:ing)? with your (?:application|candidacy)\\b",
							null, PENDING_CONDITION),
					phrase("\\b(?:moving|move|go|going) forward with (?:other|another) (?:candidates?|applicants?)\\b|\\bproceed(?:ing)? with (?:other|another) (?:candidates?|applicants?)\\b"),
					// "we'll let you know when the position has been filled" announces a future event, not this one.
					// Only a time word directly before the phrase counts: "After careful review, … the position has
					// been filled" is a fact.
					phrase("position has been filled",
							"\\b(?:when|after|as\\s+soon\\s+as|until|once)(?:\\s+(?:the|this|that|our|a|an)(?:\\s+[\\w-]+){0,4})?\\s+\\z",
							null),
					phrase("\\b(?:you|your (?:application|candidacy|profile)) (?:(?:have|has|were|was|are) )?not (?:been )?(?:selected|chosen)\\b"),
					phrase("decided not to proceed"),
					// Owner's live misses: "we've decided not to move forward at this time", "you are not among those
					// selected for further consideration", "your applications will not be progressing further".
					phrase("\\bdecided not to (?:move forward|progress|advance)\\b", null, PENDING_CONDITION),
					// Second person only: "Applications that will not be progressed are notified…" is boilerplate.
					phrase("\\byou (?:are|were) not among (?:those|the (?:candidates|applicants)) (?:selected|chosen)\\b(?![^.!?\\n]{0,30}\\byet\\b)"),
					phrase("\\b(?:you|your (?:application|candidacy)s?) (?:will not|won't) be progress(?:ing|ed)\\b", null,
							PENDING_CONDITION),
					phrase("\\b(?:selected|chosen|hired|offered the (?:position|role) to) (?:another|a different) (?:candidate|applicant)\\b"),
					phrase("\\bextended (?:an|the|our) offer to (?:another|a different) (?:candidate|applicant)\\b"),
					phrase("\\bpursue (?:other )?candidates whose\\b"),
					// "we have determined that there are other candidates that more closely match our requirements"
					phrase("\\b(?:other|another) (?:candidates?|applicants?) (?:who|that|whose)(?: [\\w-]+){0,3}? (?:more closely|most closely|better|more) (?:match|matches|fit|fits|align|aligns|meet|meets)\\b"))),
			new Rule("reject-weak", DetectedStatus.REJECTED, 0.80, Guard.REJECTION,
					"\\bunfortunately\\b(?=[\\s\\S]{0,200}?\\b(?:application|candidacy)\\b)",
					"(?<=\\b(?:application|candidacy)\\b[\\s\\S]{0,200})\\bunfortunately\\b",
					// "…but you were a close second": soft, since it often comes with another role (follow-up case 3).
					"\\b(?:you were|you're|you are) (?:a |the )?close second\\b(?![-\\w])"),
			new Rule("offer", DetectedStatus.OFFER, 0.95, Guard.OFFER,
					// "Pleased to offer you" needs an employment object: not "an interview", "the opportunity to…" or
					// "a place in our talent community". Up to three words (a title) may come between, none of them a
					// preposition or a non-job object.
					"pleased to offer you (?:the |a |an )?(?:(?!(?:interview|opportunity|chance|place|spot|seat|invitation|assessment|test|call|meeting|for|to|in|on|with|of|at)\\b)[\\w,-]+ ){0,3}?(?:position|role|job|employment)\\b",
					"pleased to extend (?:to )?(?:you )?(?:an?|this|the|our) (?:formal |written |verbal )?offer",
					"\\b(?:attached|enclosed|attaching|sending|find) [^.!?\\n]{0,30}\\boffer letter\\b",
					"\\boffer letter (?:is|has been) (?:attached|enclosed|sent)\\b", "\\bextend (?:you )?an offer\\b"),
			new Rule("interview-invite", DetectedStatus.INTERVIEW, 0.92, Guard.INVITATION,
					"\\b(?:like|love) to (?:schedule|set up)\\b",
					"\\binvit(?:e|ed|es|ing|ation)\\b[^.!?\\n]{0,30}\\binterview", "\\binterview invitation\\b",
					// A subject naming a kind of interview: "Technical Interview - Pat", "Re: Phone Interview with
					// Contoso- Data Analyst", "Confirmed: Contoso Teams interview (Jordan)". Not advice or marketing
					// ("5 Phone Interview Tips", "How to ace your technical interview").
					"\\A(?:(?:re|fw|fwd|confirmed|reminder|updated?)\\h*:\\h*)*(?![^\\n]*\\b(?:you|your|tips|how|ace|ready|prepare|prep|guide|questions|mock|webinar|workshop|cancell?ed|outcome|decision|feedback|update)\\b)(?:[^\\n]{0,60}?\\h)?(?:technical|phone|video|virtual|teams|zoom|onsite|on-site|final|panel|behavioral)[\\h-]+interview\\b(?=\\h*(?:\\n|\\z|[-–(:|]|with\\b|for\\b))",
					"\\b(?:share|send|provide|confirm|let (?:me|us) know|what is|what's) (?:me |us )?your availability\\b",
					"\\bschedule (?:a|an|your) (?:(?:quick|brief|short|initial|first|\\d+[-\\s]?(?:minute|min))\\s+)?(?:(?:phone|video|technical|virtual|intro|introductory)\\s+)?(?:call|chat|interview|phone screen|screen|conversation)\\b"),
			new Rule("oa-platform", DetectedStatus.OA, 0.95, Guard.INVITATION,
					"\\b(?:invit\\w*|complete|take|start)\\b[^.!?\\n]{0,60}\\b(?:hackerrank|codesignal|codility|hirevue)\\b",
					"\\b(?:hackerrank|codesignal|codility|hirevue)\\b[^.!?\\n]{0,60}\\b(?:invit\\w*|complete|take|start)\\b",
					"\\bonline assessment\\b",
					// The reader's own assessment: "Next Steps: Contoso Skills Assessment", "Please schedule your
					// assessments here", "we invite you to a short assessment". Never "how our skills assessments work".
					"\\binvit\\w* you to (?:[\\w-]+ ){0,4}?assessments?\\b",
					"\\bnext steps?\\h*:\\h*[^.!?\\n]{0,60}?\\bassessments?\\b",
					"\\bnext step (?:is|will be) (?:to (?:complete|take) )?(?:an?|your|the) [^.!?\\n]{0,60}?\\bassessments?\\b",
					// Never "your application and assessment" nor "your assessment has been received".
					"\\b(?:schedule|complete|take|start|begin) (?:your|the|these|this) (?:(?!(?:application|resume|résumé|cv)\\b)[\\w-]+ ){0,2}?assessments?\\b(?! (?:has|have) been (?:received|submitted|completed)\\b)",
					"\\bcoding (?:challenge|assessment)\\b", "\\btake[-\\s]home\\b"),
			new Rule("applied-confirm", DetectedStatus.APPLIED, 0.95, Guard.NONE,
					"\\bthank(?:s| you) for (?:applying|your application)\\b",
					"\\bthank(?:s| you) for your interest in (?:the|our|this) [^.!?\\n]{0,80}?\\b(?:position|role|opening|job)\\b",
					"\\bwe(?:'ve| have)? received your application\\b",
					// Workday: "Thank you for your resume submission with Contoso", "Congratulations on completing your
					// application for…"
					"\\bthank(?:s| you) for your (?:resume|résumé|cv) submission\\b",
					"\\b(?:congratulations on|thank(?:s| you) for) (?:completing|submitting) your (?:job )?application\\b",
					"\\byour application (?:was|has been) (?:successfully )?(?:sent|submitted|received)\\b",
					// Subjects: "Application Received - Thank You!", "Application Success: Data Analyst"
					"\\Aapplication (?:received|success)\\b", "\\bwe(?:'re| are) (?:currently )?reviewing your application\\b",
					// iCIMS subject: "Thank You from Contoso - Data Analyst Application"
					"\\Athank(?:s| you) from [^\\n]{1,100}?\\h[-–]\\h[^\\n]{1,200}?\\happlication\\h*(?:\\n|\\z)",
					// A subject thanking for interest in a job title, not a company ("Thanks for your interest in
					// Contoso" opens many rejections): "Thank You for your interest in Data Analyst Intern at Contoso"
					// Never plural or generic ("…interest in Software Engineering opportunities at Contoso" is a
					// talent-community mail).
					"\\Athank(?:s| you) (?:for|in) your interest in (?![^\\n]*\\b(?:roles|positions|opportunities|internships|openings|programs|jobs|careers|community)\\b)[^\\n]{0,150}?\\b(?:intern(?:ship)?|engineer(?:ing)?|developer|analyst|scientist|co-?op|position|role)\\b"),
			// Candidate-account admin, privacy notices and an application only started, not submitted (the ATS sends
			// a separate confirmation when it is).
			// Subject only: status mail often mentions a password reset or a code in its footer.
			new Rule("ignore-account", DetectedStatus.IGNORE, 0.95, Guard.NONE,
					"\\A[^\\n]*?\\bverify your (?:candidate |email )?(?:account|email(?: address)?)\\b",
					"\\A[^\\n]*?(?:\\breset your password\\b|\\bpassword reset\\b)",
					"\\A[^\\n]*?(?:\\bone-time (?:password|passcode|code)\\b|\\b(?:verification|security) (?:code|passcode)\\b)",
					"\\Aapplicant privacy (?:notice|policy|statement)\\b",
					"\\A[^\\n]*?\\byou(?:'ve| have) started your (?:job )?application\\b"),
			// An assessment platform's receipt: "Assessment Completed - Confirmation Code Enclosed".
			new Rule("ignore-receipt", DetectedStatus.IGNORE, 0.95, Guard.NONE,
					"\\A[^\\n]*?\\bassessment (?:completed?|submitted|received)\\b",
					"\\A[^\\n]*?\\bconfirmation code\\b"),
			// AI-interview platforms nudging contributors: "Your interview is still waiting on your dashboard".
			new Rule("ignore-marketing", DetectedStatus.IGNORE, 0.95, Guard.NONE,
					"\\b(?:is|are) (?:still )?waiting (?:for you )?on your (?:\\w+ )?dashboard\\b"),
			new Rule("ignore-linkedin", DetectedStatus.IGNORE, 0.95, Guard.NONE, "\\byour application was viewed\\b",
					"\\bjobs you may be interested in\\b", "\\bnew jobs (?:for you|matching)\\b", "\\bjob alerts?\\b"),
			new Rule("ignore-job-posting", DetectedStatus.IGNORE, 0.92, Guard.NONE,
					"\\b(?:new|recommended|similar) (?:jobs?|positions?|roles?|openings?)\\b", "\\b(?:is|are) hiring\\b",
					"\\b(?:position|role|job) (?:is|are) (?:now )?(?:available|open)\\b", "\\bapply now\\b",
					"\\byou may be a (?:good|great) fit\\b", "\\bbased on your (?:profile|preferences|saved search)\\b",
					"\\bunsubscribe from (?:these|job) alerts\\b"));

	/** Sentence ends: terminal punctuation before whitespace, or a blank line (the subject ends with one). */
	private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s)|\\n[ \\t]*\\n");

	/**
	 * A sentence about applicants in general, not about this one ("we can't respond to every applicant"). Checked on
	 * the sentence without the match itself.
	 */
	private static final Pattern GENERIC = compile(
			"\\b(?:every|each|all) (?:applicants?|candidates?|applications?)\\b|\\bhigh volume\\b|\\blarge (?:number|volume)\\b");

	/**
	 * A sentence whose subject is applicants in general ("Applicants not selected will not be contacted",
	 * "Shortlisted candidates will be invited to interview", "Those who…"). Only the sentence start counts, so a
	 * rejection's object ("we will move forward with more qualified candidates") is never generic.
	 */
	private static final Pattern GENERIC_SUBJECT = compile(
			"\\A[\\s\\-*\u2022]*(?:(?:only |all )?(?:shortlisted |selected |qualified |successful )?(?:applicants|candidates)\\b|(?:those|individuals) (?:who|whose|that|selected|shortlisted|chosen|invited)\\b)");

	/**
	 * Applicants in general anywhere in a sentence ("we will invite shortlisted candidates to interview"). Only
	 * invitations are skipped for it: a rejection's object is often "more qualified candidates".
	 */
	private static final Pattern GENERIC_PLURAL = compile(
			"\\b(?:shortlisted|selected|qualified|successful|top) (?:candidates|applicants)\\b|\\b(?:candidates|applicants) will\\b");

	/**
	 * The reader as one of the plural ("as one of our top candidates", "you are among our top candidates"): not
	 * applicants in general. Without "as" or "you are" it is still general ("only one of the shortlisted candidates
	 * will be invited").
	 */
	private static final Pattern ADDRESSED_PLURAL = compile(
			"\\b(?:as|you are|you're|you were) (?:one of|among) (?:our|the) (?:shortlisted |selected |qualified |successful |top )?(?:candidates|applicants)\\b");

	/** Before a status statement, these negate it ("we will never extend an offer without an interview"). */
	private static final Pattern NEGATION = compile("\\b(?:never|not|no|without|won't|will not)\\b");

	/** Anywhere in a sentence, these describe a hiring process rather than invite to a step of it. */
	private static final Pattern PROCESS = compile("\\b(?:typically|usually|generally|process|consists? of|includes?)\\b");

	/** Before the match, these make the sentence hypothetical ("if you are selected", "next steps may include"). */
	private static final Pattern CONDITIONAL_BEFORE = compile(
			"\\b(?:if|may|might|should|once|unless|whether|until|before)\\b");

	/** After the match, these make it hypothetical ("we'll schedule an interview if there's a match"). */
	private static final Pattern CONDITIONAL_AFTER = compile("\\b(?:if|unless|should)\\b");

	/** Polite conditionals that do not make an invitation hypothetical. */
	private static final Pattern POLITE = compile(
			"\\blet (?:me|us) know if\\b|\\bif you(?:'re| are) (?:still )?(?:interested|available)\\b|\\bif (?:that|this|these|those|any of these)\\b");

	@Override
	public Classification classify(EmailMessage email) {
		String text = text(email);
		List<Integer> sentenceEnds = sentenceEnds(text);
		Map<DetectedStatus, Classification> best = new EnumMap<>(DetectedStatus.class);
		for (Rule rule : RULES) {
			if (rule.firesIn(text, sentenceEnds)) {
				best.merge(rule.status(), new Classification(rule.status(), rule.confidence(), rule.id()),
						(a, b) -> b.confidence() > a.confidence() ? b : a);
			}
		}
		if (isUnderAny(email.fromAddress(), JOB_SITE_SENDERS)) {
			// A job site's "Take a skills assessment to stand out" is marketing, never an employer's assessment.
			best.remove(DetectedStatus.OA);
		}
		if (isNurtureSender(email.fromAddress())) {
			// A talent-community newsletter thanks for "applying" to the community, never to a job.
			best.remove(DetectedStatus.APPLIED);
			best.merge(DetectedStatus.IGNORE, NURTURE, (a, b) -> b.confidence() > a.confidence() ? b : a);
		}
		Classification result = PRECEDENCE.stream()
			.filter(best::containsKey)
			.map(best::get)
			.findFirst()
			.orElse(Classification.NONE);

		// Bulk mail is a posting only when nothing but IGNORE fired: a soft (0.80) rejection sent in bulk stays a
		// rejection and goes to review instead of being dismissed.
		boolean anyStatus = best.keySet().stream().anyMatch(s -> s != DetectedStatus.IGNORE);
		boolean confidentIgnore = result.status() == DetectedStatus.IGNORE && result.confidence() >= CONFIDENT;
		if (email.bulk() && !anyStatus && !confidentIgnore && BULK_WORDS.matcher(text).find()) {
			result = BULK_POSTING;
		}
		// Cold outreach ("Would you be interested in interviewing?"), events and prep material read like a step but may
		// not be one: the step is kept, held below the threshold so the email goes to review rather than acting (or
		// letting a weaker status such as APPLIED or IGNORE win).
		if ((result.status() == DetectedStatus.INTERVIEW || result.status() == DetectedStatus.OA)
				&& result.confidence() > OUTREACH_CAP && OUTREACH_OR_EVENT.matcher(text).find()) {
			result = new Classification(result.status(), OUTREACH_CAP, result.rule() + "+outreach");
		}
		// The safety net: never let a rejection the rules missed pass as a confident confirmation or be dismissed as
		// a posting. It only lowers confidence and never changes the status.
		if (CAPPED_STATUSES.contains(result.status()) && result.confidence() > REJECTION_SIGNAL_CAP
				&& hasRejectionSignal(text, sentenceEnds)) {
			return new Classification(result.status(), REJECTION_SIGNAL_CAP, result.rule() + CAPPED_SUFFIX);
		}
		return result;
	}

	/**
	 * Whether the email holds rejection wording, by the same check as the safety net: rejection vocabulary anywhere,
	 * or a progress word negated in its own sentence. True even when no rule fired (UNKNOWN).
	 */
	static boolean hasRejectionSignal(EmailMessage email) {
		String text = text(email);
		return hasRejectionSignal(text, sentenceEnds(text));
	}

	/**
	 * Rejection vocabulary anywhere, a progress word negated in its own sentence ("we can't move forward"), or an
	 * invitation verb with a negation before it in its sentence ("we will not be scheduling an interview").
	 */
	private static boolean hasRejectionSignal(String fullText, List<Integer> sentenceEnds) {
		String text = withoutBoilerplate(fullText, sentenceEnds);
		if (REJECTION_SIGNAL.matcher(text).find()) {
			return true;
		}
		Matcher other = OTHER_APPLICANTS.matcher(text);
		while (other.find()) {
			int sentenceStart = sentenceAround(sentenceEnds, text.length(), other.start(), other.end())[0];
			Matcher standOut = STAND_OUT_BEFORE.matcher(text.substring(sentenceStart, other.start()));
			if (!standOut.find()
					|| STAND_OUT_NEGATION.matcher(text.substring(sentenceStart, sentenceStart + standOut.start()))
						.find()) {
				return true;
			}
		}
		Matcher whose = CANDIDATES_WHOSE.matcher(text);
		while (whose.find()) {
			int sentenceStart = sentenceAround(sentenceEnds, text.length(), whose.start(), whose.end())[0];
			String sentence = text.substring(sentenceStart);
			if (!GENERIC_SUBJECT.matcher(sentence).find()
					&& !CONTACT_BEFORE.matcher(text.substring(sentenceStart, whose.start())).find()) {
				return true;
			}
		}
		Matcher invite = INVITE_VERB.matcher(text);
		while (invite.find()) {
			int sentenceStart = sentenceAround(sentenceEnds, text.length(), invite.start(), invite.end())[0];
			String before = text.substring(sentenceStart, invite.start());
			if (NEGATOR.matcher(before).find() && !NOUN_BEFORE.matcher(before).find()) {
				return true;
			}
		}
		Matcher m = FORWARD.matcher(text);
		while (m.find()) {
			int[] bounds = sentenceAround(sentenceEnds, text.length(), m.start(), m.end());
			if (m.group().toLowerCase(Locale.ROOT).equals("progress")
					&& NOUN_BEFORE.matcher(text.substring(bounds[0], m.start())).find()) {
				continue;
			}
			if (NEGATOR.matcher(text.substring(bounds[0], bounds[1])).find()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Ruling M2-R24: confirmation boilerplate that is conditional or about applicants in general ("If you are not
	 * selected…", "Candidates not selected for a phone interview will be notified", "Unfortunately, due to the high
	 * volume… we are unable to provide feedback", "If… other candidates have experiences better aligned…, you may not
	 * hear from us") is not a rejection signal. Each sentence it fills is blanked (same length, so sentence ends stay
	 * put). Only the boilerplate clause is blanked: a clause after it ("…; at this time we have chosen other
	 * applicants") and every other sentence still count.
	 */
	private static final Pattern BOILERPLATE = compile(
			"\\A[\\s\\-*\u2022]*(?:if|should) (?:you are|you're|you) not (?:be )?selected\\b"
					+ "|\\b(?:candidates|applicants|those) not selected\\b[^.!?;\u2014\u2013]*\\bwill (?:not )?be (?:notified|contacted)\\b"
					+ "|\\A[\\s\\-*\u2022]*unfortunately,? due to the (?:high|large|overwhelming|significant) (?:volume|number)\\b[^.!?;\u2014\u2013]*\\b(?:unable|not able|cannot|can't|can not)\\b(?: to)? "
					+ "(?:provide (?:(?:individual|individualized|personal|personalized|specific) )?feedback|(?:respond|reply) (?:to )?(?:each|every|all|everyone|individual(?:ly)?)\\b)"
					+ "|\\A[\\s\\-*\u2022]*if\\b[^.!?;\u2014\u2013]*\\bother (?:candidates|applicants)\\b[^.!?;\u2014\u2013]*\\byou (?:may|might) not hear (?:back )?from us\\b");

	/**
	 * Where a boilerplate clause ends inside its sentence: a dash, a semicolon, ", and", or a period with no space
	 * after it ("…on file.Unfortunately…"). What follows is checked as usual.
	 */
	private static final Pattern CLAUSE_END = compile("[\u2014\u2013;]|\\s-\\s|,\\s*and\\b|\\.(?=\\S)");

	private static String withoutBoilerplate(String text, List<Integer> sentenceEnds) {
		StringBuilder out = null;
		int start = 0;
		for (int i = 0; i <= sentenceEnds.size(); i++) {
			int end = i < sentenceEnds.size() ? sentenceEnds.get(i) : text.length();
			Matcher m = end > start ? BOILERPLATE.matcher(text.substring(start, end)) : null;
			if (m != null && m.find()) {
				if (out == null) {
					out = new StringBuilder(text);
				}
				String sentence = text.substring(start, end);
				Matcher clauseEnd = CLAUSE_END.matcher(sentence);
				int stop = clauseEnd.find(m.end()) ? clauseEnd.start() : sentence.length();
				for (int j = start + m.start(); j < start + stop; j++) {
					out.setCharAt(j, ' ');
				}
			}
			start = end + 1;
		}
		return out == null ? text : out.toString();
	}

	/** Start and end of the sentence holding {@code [start, end)}. */
	private static int[] sentenceAround(List<Integer> sentenceEnds, int length, int start, int end) {
		int sentenceStart = 0;
		int sentenceEnd = length;
		for (int e : sentenceEnds) {
			if (e < start) {
				sentenceStart = e + 1;
			}
			else if (e >= end) {
				sentenceEnd = e;
				break;
			}
		}
		return new int[] { sentenceStart, sentenceEnd };
	}

	private static boolean isNurtureSender(String fromAddress) {
		return isUnderAny(fromAddress, NURTURE_SENDERS);
	}

	private static boolean isUnderAny(String fromAddress, List<String> domains) {
		if (fromAddress == null || fromAddress.indexOf('@') < 0) {
			return false;
		}
		String host = fromAddress.substring(fromAddress.lastIndexOf('@') + 1).strip().toLowerCase(Locale.ROOT);
		return domains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
	}

	/** Whether the rejection safety net capped this classification (it holds rejection vocabulary). */
	static boolean isRejectionCapped(Classification classification) {
		return classification.rule() != null && classification.rule().endsWith(CAPPED_SUFFIX);
	}

	/** Subject, a blank line, and the first {@link #BODY_CHARS} of the body, normalized. */
	static String text(EmailMessage email) {
		return normalize(email.subject()) + "\n\n" + normalize(bodyStart(email));
	}

	/** The first {@link #BODY_CHARS} of the body ({@code ""} if there is none). */
	static String bodyStart(EmailMessage email) {
		String body = email.bodyText() == null ? "" : email.bodyText();
		return body.length() > BODY_CHARS ? body.substring(0, BODY_CHARS) : body;
	}

	/**
	 * Curly apostrophes made straight, non-breaking spaces made plain, and the HTML entities an HTML-to-text
	 * conversion leaves behind ("&amp;nbsp;", "&amp;amp;") decoded; null becomes {@code ""}.
	 */
	static String normalize(String s) {
		if (s == null) {
			return "";
		}
		String decoded = s.indexOf('&') < 0 ? s
				: HTML_SPACE.matcher(s).replaceAll(" ")
					.replace("&rsquo;", "'")
					.replace("&lsquo;", "'")
					.replace("&#39;", "'")
					.replace("&apos;", "'")
					.replace("&quot;", "\"")
					.replace("&ndash;", "\u2013")
					.replace("&mdash;", "\u2014")
					.replace("&amp;", "&");
		return decoded.replace((char) 0x2019, '\'').replace((char) 0x2018, '\'').replace((char) 0xA0, ' ');
	}

	private static final Pattern HTML_SPACE = Pattern.compile("&(?:nbsp|#160|#xa0);", Pattern.CASE_INSENSITIVE);

	private static List<Integer> sentenceEnds(String text) {
		List<Integer> ends = new ArrayList<>();
		Matcher m = SENTENCE_END.matcher(text);
		while (m.find()) {
			ends.add(m.start());
		}
		return ends;
	}

	/**
	 * Case-insensitive, with a literal space in the source meaning any run of whitespace (bodies are often
	 * hard-wrapped). Rule patterns contain no spaces inside character classes.
	 */
	private static Pattern compile(String regex) {
		return Pattern.compile(regex.replace(" ", "\\s+"), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	}

	private static Phrase phrase(String regex) {
		return new Phrase(compile(regex), null, null);
	}

	private static Phrase phrase(String regex, String skipBefore, String skipAfter) {
		return new Phrase(compile(regex), skipBefore == null ? null : compile(skipBefore),
				skipAfter == null ? null : compile(skipAfter));
	}

	/**
	 * Which parts of a match's sentence may make the match hypothetical. Every guard but {@link #NONE} skips a
	 * match whose sentence has applicants in general as its subject, or a conditional ("if", "may", "until"…)
	 * before the match.
	 */
	private enum Guard {

		/** Never skipped. */
		NONE(false, false, false),
		/**
		 * A strong rejection. Not skipped for "high volume" sentences ("given the large number of applicants, we
		 * have decided to move forward with other candidates") nor for negations ("we are not able to move
		 * forward"): a lost rejection is worse than an extra review.
		 */
		STRONG_REJECTION(false, false, false),
		/** A weak rejection: also skipped in sentences about every applicant or the volume of applications. */
		REJECTION(true, false, false),
		/** An offer: also skipped after a negation ("we will never extend an offer without an interview"). */
		OFFER(true, true, false),
		/**
		 * An invitation to a step (interview, assessment): also skipped after a negation ("we will not schedule an
		 * interview", "decided not to invite you to interview"), when a conditional follows it, when the sentence
		 * describes the process ("typically includes"), or when it mentions applicants in general anywhere ("we will
		 * invite shortlisted candidates to interview").
		 */
		INVITATION(true, true, true);

		final boolean generic;

		final boolean negation;

		final boolean prospect;

		Guard(boolean generic, boolean negation, boolean prospect) {
			this.generic = generic;
			this.negation = negation;
			this.prospect = prospect;
		}

	}

	/**
	 * A rule pattern, optionally skipped when {@code skipBefore} matches the part of its sentence before it, or
	 * {@code skipAfter} the part after it.
	 */
	private record Phrase(Pattern pattern, Pattern skipBefore, Pattern skipAfter) {
	}

	private record Rule(String id, DetectedStatus status, double confidence, Guard guard, List<Phrase> phrases) {

		Rule(String id, DetectedStatus status, double confidence, Guard guard, String... regexes) {
			this(id, status, confidence, guard, Arrays.stream(regexes).map(RuleClassifier::phrase).toList());
		}

		boolean firesIn(String text, List<Integer> sentenceEnds) {
			for (Phrase phrase : phrases) {
				Matcher m = phrase.pattern().matcher(text);
				while (m.find()) {
					if (guard == Guard.NONE || !hypothetical(phrase, text, sentenceEnds, m.start(), m.end())) {
						return true;
					}
				}
			}
			return false;
		}

		private boolean hypothetical(Phrase phrase, String text, List<Integer> sentenceEnds, int start, int end) {
			int[] bounds = sentenceAround(sentenceEnds, text.length(), start, end);
			int sentenceStart = bounds[0];
			int sentenceEnd = bounds[1];
			String sentence = text.substring(sentenceStart, sentenceEnd);
			String rawBefore = text.substring(sentenceStart, start);
			String rawAfter = text.substring(end, sentenceEnd);
			String rest = rawBefore + " | " + rawAfter;
			if (GENERIC_SUBJECT.matcher(sentence).find() || guard.generic && GENERIC.matcher(rest).find()) {
				return true;
			}
			String before = POLITE.matcher(rawBefore).replaceAll(" ");
			if (CONDITIONAL_BEFORE.matcher(before).find()
					|| phrase.skipBefore() != null && phrase.skipBefore().matcher(rawBefore).find()
					|| phrase.skipAfter() != null && phrase.skipAfter().matcher(rawAfter).find()) {
				return true;
			}
			if (guard.negation && NEGATION.matcher(before).find()) {
				return true;
			}
			if (!guard.prospect) {
				return false;
			}
			String after = POLITE.matcher(rawAfter).replaceAll(" ");
			// GENERIC_PLURAL looks at the whole sentence: the match itself may contain the plural ("invite
			// shortlisted candidates to interview").
			return CONDITIONAL_AFTER.matcher(after).find() || PROCESS.matcher(rest).find()
					|| GENERIC_PLURAL.matcher(ADDRESSED_PLURAL.matcher(sentence).replaceAll(" ")).find();
		}

	}

}

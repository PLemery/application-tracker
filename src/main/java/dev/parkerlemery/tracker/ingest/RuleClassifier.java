package dev.parkerlemery.tracker.ingest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Classifies an email with an ordered list of phrase rules over its subject and the start of its body.
 * Precedence decides between statuses ({@code REJECTED > OFFER > INTERVIEW > OA > APPLIED > IGNORE}), then
 * confidence within the winning status. Rules for phrases that also turn up in boilerplate ("if there's a match,
 * we'll reach out to schedule an interview", "unfortunately we can't respond to every applicant") skip a match
 * whose sentence is conditional or generic.
 */
@Component
public class RuleClassifier implements EmailClassifier {

	static final int BODY_CHARS = 5000;

	private static final List<DetectedStatus> PRECEDENCE = List.of(DetectedStatus.REJECTED, DetectedStatus.OFFER,
			DetectedStatus.INTERVIEW, DetectedStatus.OA, DetectedStatus.APPLIED, DetectedStatus.IGNORE);

	static final double CONFIDENT = 0.9;

	private static final Classification BULK_POSTING = new Classification(DetectedStatus.IGNORE, 0.90,
			"ignore-bulk-posting");

	/** Words that make a bulk email look like a posting or careers newsletter. */
	private static final Pattern BULK_WORDS = compile("\\b(?:apply|jobs|positions|openings|hiring)\\b");

	private static final List<Rule> RULES = List.of(
			new Rule("reject-strong", DetectedStatus.REJECTED, 0.95, Guard.PREFIX,
					"decided to (?:move forward|proceed|pursue|go)(?: with)? (?:other|another) (?:candidates?|applicants?)",
					"(?:will not|won't|not to) (?:be )?(?:moving|move) forward with your (?:application|candidacy)",
					"position has been filled", "\\bnot (?:been )?selected\\b", "decided not to proceed"),
			new Rule("reject-weak", DetectedStatus.REJECTED, 0.80, Guard.PREFIX,
					"\\bunfortunately\\b(?=[\\s\\S]{0,200}?\\b(?:application|candidacy)\\b)",
					"(?<=\\b(?:application|candidacy)\\b[\\s\\S]{0,200})\\bunfortunately\\b"),
			new Rule("offer", DetectedStatus.OFFER, 0.95, Guard.PREFIX,
					"pleased to (?:offer you|extend (?:to )?(?:you )?(?:an?|this|the|our) (?:formal |written |verbal )?offer)",
					"\\boffer letter\\b", "\\bextend (?:you )?an offer\\b"),
			new Rule("interview-invite", DetectedStatus.INTERVIEW, 0.92, Guard.SENTENCE,
					"\\b(?:like|love) to (?:schedule|set up|invite you\\b(?! to (?:apply|join|subscribe|register|explore|check|browse|view|a webinar)))",
					"\\binvit(?:e|ed|es|ing|ation)\\b[^.!?\\n]{0,30}\\binterview",
					"\\byour availability\\b",
					"\\bschedule (?:a|an|your) (?:(?:quick|brief|short|initial|first|\\d+[-\\s]?(?:minute|min))\\s+)?(?:(?:phone|video|technical|virtual|intro|introductory)\\s+)?(?:call|chat|interview|phone screen|screen|conversation)\\b"),
			new Rule("oa-platform", DetectedStatus.OA, 0.95, Guard.SENTENCE,
					"\\b(?:hackerrank|codesignal|codility|hirevue)\\b", "\\bonline assessment\\b",
					"\\bcoding (?:challenge|assessment)\\b", "\\btake[-\\s]home\\b"),
			new Rule("applied-confirm", DetectedStatus.APPLIED, 0.95, Guard.NONE,
					"\\bthank(?:s| you) for (?:applying|your application)\\b",
					"\\bthank(?:s| you) for your interest in (?:the|our|this) [^.!?\\n]{0,80}?\\b(?:position|role|opening|job)\\b",
					"\\bwe(?:'ve| have)? received your application\\b",
					"\\byour application (?:was|has been) (?:successfully )?(?:sent|submitted|received)\\b"),
			new Rule("ignore-linkedin", DetectedStatus.IGNORE, 0.95, Guard.NONE, "\\byour application was viewed\\b",
					"\\bjobs you may be interested in\\b", "\\bnew jobs (?:for you|matching)\\b", "\\bjob alerts?\\b"),
			new Rule("ignore-job-posting", DetectedStatus.IGNORE, 0.92, Guard.NONE,
					"\\b(?:new|recommended|similar) (?:jobs?|positions?|roles?|openings?)\\b", "\\b(?:is|are) hiring\\b",
					"\\b(?:position|role|job) (?:is|are) (?:now )?(?:available|open)\\b", "\\bapply now\\b",
					"\\byou may be a (?:good|great) fit\\b", "\\bbased on your (?:profile|preferences|saved search)\\b",
					"\\bunsubscribe from (?:these|job) alerts\\b"));

	/** Sentence ends: terminal punctuation before whitespace, or a blank line (the subject ends with one). */
	private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s)|\\n[ \\t]*\\n");

	/** A sentence about applicants in general, not about this one. */
	private static final Pattern GENERIC = compile(
			"\\b(?:every|each|all) (?:applicants?|candidates?|applications?)\\b|\\bhigh volume\\b|\\blarge (?:number|volume)\\b|\\b(?:candidates|applicants) who\\b");

	/** Before the match, these make the sentence hypothetical ("if you are selected", "next steps may include"). */
	private static final Pattern CONDITIONAL_BEFORE = compile(
			"\\b(?:if|may|might|should|once|unless|whether)\\b");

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
		Classification result = PRECEDENCE.stream()
			.filter(best::containsKey)
			.map(best::get)
			.findFirst()
			.orElse(Classification.NONE);

		boolean confidentStatus = best.values()
			.stream()
			.anyMatch(c -> c.status() != DetectedStatus.IGNORE && c.confidence() >= CONFIDENT);
		boolean confidentIgnore = result.status() == DetectedStatus.IGNORE && result.confidence() >= CONFIDENT;
		if (email.bulk() && !confidentStatus && !confidentIgnore && BULK_WORDS.matcher(text).find()) {
			return BULK_POSTING;
		}
		return result;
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

	/** Curly apostrophes made straight and non-breaking spaces made plain; null becomes {@code ""}. */
	static String normalize(String s) {
		return s == null ? "" : s.replace((char) 0x2019, '\'').replace((char) 0x2018, '\'').replace((char) 0xA0, ' ');
	}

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

	/** Which part of a match's sentence may make the match hypothetical. */
	private enum Guard {

		/** Never skipped. */
		NONE,
		/** Skipped when generic, or when a conditional comes before it in its sentence. */
		PREFIX,
		/** Also skipped when a conditional ("if", "unless", "should") follows it in its sentence. */
		SENTENCE

	}

	private record Rule(String id, DetectedStatus status, double confidence, Guard guard, List<Pattern> patterns) {

		Rule(String id, DetectedStatus status, double confidence, Guard guard, String... regexes) {
			this(id, status, confidence, guard, Arrays.stream(regexes).map(RuleClassifier::compile).toList());
		}

		boolean firesIn(String text, List<Integer> sentenceEnds) {
			for (Pattern pattern : patterns) {
				Matcher m = pattern.matcher(text);
				while (m.find()) {
					if (guard == Guard.NONE || !hypothetical(text, sentenceEnds, m.start(), m.end())) {
						return true;
					}
				}
			}
			return false;
		}

		private boolean hypothetical(String text, List<Integer> sentenceEnds, int start, int end) {
			int sentenceStart = 0;
			int sentenceEnd = text.length();
			for (int e : sentenceEnds) {
				if (e < start) {
					sentenceStart = e + 1;
				}
				else if (e >= end) {
					sentenceEnd = e;
					break;
				}
			}
			if (GENERIC.matcher(text.substring(sentenceStart, sentenceEnd)).find()) {
				return true;
			}
			String before = POLITE.matcher(text.substring(sentenceStart, start)).replaceAll(" ");
			if (CONDITIONAL_BEFORE.matcher(before).find()) {
				return true;
			}
			String after = POLITE.matcher(text.substring(end, sentenceEnd)).replaceAll(" ");
			return guard == Guard.SENTENCE && CONDITIONAL_AFTER.matcher(after).find();
		}

	}

}

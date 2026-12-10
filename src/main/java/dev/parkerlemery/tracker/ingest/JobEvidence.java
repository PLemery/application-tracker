package dev.parkerlemery.tracker.ingest;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Whether an email is about a job at all: Parker's two-signal rule. A strong signal (a job-site sender or a
 * distinctive phrase) scores 2, a job word scores 1, and each signal counts once however often it appears. A
 * recruiter writing from a plain company address passes; an apartment, loan or school "application received"
 * email does not.
 */
final class JobEvidence {

	static final int REQUIRED = 2;

	static final int STRONG = 2;

	static final int NORMAL = 1;

	private static final List<Pattern> STRONG_PHRASES = compileAll("\\byour candidacy\\b", "\\btalent acquisition\\b",
			"\\bhiring team\\b", "\\brecruiting team\\b", "\\btalent team\\b", "\\binterview process\\b",
			// "applying for the Data Analyst position", "applying to the Software Engineer Intern (2027 Summer U.S.)…"
			// (a dot only inside an abbreviation: never past the end of the sentence)
			"\\bapplying (?:for|to) (?:the |our )?(?:[^.!?\\n]{1,100}? (?:position|role)\\b|(?:[^.!?\\n]|\\.(?!\\s)){0,100}?\\b(?:intern(?:ship)?|engineer(?:ing)?|developer|analyst|scientist|co-?op)\\b)",
			"\\bapplication for the [^.!?\\n]{1,100}? (?:position|role)\\b");

	private static final List<Pattern> JOB_WORDS = compileAll("\\bpositions?\\b", "\\broles?\\b", "\\bjobs?\\b",
			"\\bopenings?\\b", "\\binternships?\\b", "\\binterns?\\b", "\\bcandidates?\\b",
			"\\b(?:resumes?|résumés?|cvs?)(?![\\p{L}\\p{N}])", "\\brecruiters?\\b", "\\brecruiting\\b", "\\bhiring\\b",
			"\\binterviews?\\b");

	private JobEvidence() {
	}

	/** The email's score: sender, subject and the first {@value RuleClassifier#BODY_CHARS} body chars. */
	static int score(EmailMessage email) {
		return score(email, false);
	}

	/** As {@link #score(EmailMessage)}; a sender the user trusts is a strong signal, as a job site is. */
	static int score(EmailMessage email, boolean trustedSender) {
		String text = RuleClassifier.text(email);
		int score = 0;
		if (trustedSender || Names.isJobSiteSender(email.fromAddress())) {
			score += STRONG;
		}
		score += STRONG * count(STRONG_PHRASES, text);
		score += NORMAL * count(JOB_WORDS, text);
		return score;
	}

	private static int count(List<Pattern> signals, String text) {
		return (int) signals.stream().filter(p -> p.matcher(text).find()).count();
	}

	private static List<Pattern> compileAll(String... regexes) {
		return java.util.Arrays.stream(regexes)
			.map(r -> Pattern.compile(r.replace(" ", "\\s+"),
					Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS))
			.toList();
	}

}

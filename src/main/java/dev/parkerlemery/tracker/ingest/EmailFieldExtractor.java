package dev.parkerlemery.tracker.ingest;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Reads the company and job title out of an application confirmation with template patterns (named groups
 * {@code company} and {@code title}). Templates are tried in order over the subject, then the start of the body;
 * the first valid value for each field wins. Confident ({@value #TEMPLATE_CONFIDENCE}) only when both fields come
 * from templates (or, for a Workday sender, the company from its tenant). The templates are anchored on
 * confirmation wording, so most rejections and newsletters give at most one field and stay below the threshold.
 */
@Component
public class EmailFieldExtractor {

	static final double TEMPLATE_CONFIDENCE = 0.95;

	static final int MAX_LENGTH = 120;

	/** A captured value: anything on one line except sentence punctuation. */
	private static final String VALUE = "[^\\n.!?]{1,200}?";

	/** Where a captured company ends: punctuation, a line end, or a joining word. */
	private static final String COMPANY_END = "(?=\\h*(?:[.!?,;:()\\n]|$)|\\h+(?:(?:and|for|as)\\b|[-–|]\\h))";

	private static final List<Pattern> TEMPLATES = List.of(
			// "applying for the Backend Engineer position at Lumora", "your application for the X role"
			compile("\\b(?:applying|applied|application) (?:for|to) (?:the )?(?<title>" + VALUE
					+ ") (?:position|role|opening|job|internship)\\b(?: (?:at|with) (?<company>[^\\n.!?,;:()]{1,200}?)"
					+ COMPANY_END + ")?"),
			// "your application for Associate Software Developer has been submitted"
			compile("\\byour application for (?:the )?(?<title>" + VALUE
					+ ") (?:has been|was) (?:successfully )?(?:submitted|received|sent)\\b"),
			// Greenhouse: "we received your application for Platform Engineer, and ..."
			compile("\\breceived your application for (?:the )?(?<title>[^\\n.!?,]{1,200}?)(?=\\h*(?:[.!?,;:\\n]|$)|\\h+and\\b)"),
			// "Thank you for applying to Lumora!", "Thank you for your interest in Lumora."
			compile("\\b(?:thank(?:s| you) for (?:applying|your application|your interest)|applying|applied) (?:to|in|at|with) (?<company>[^\\n.!?,;:()]{1,200}?)"
					+ COMPANY_END),
			// LinkedIn: "your application was sent to Fernway"
			compile("\\byour application was sent to (?<company>[^\\n.!?,;:()]{1,200}?)" + COMPANY_END),
			// LinkedIn job card: a title line, then "Company · Location"
			Pattern.compile("^\\h*(?<title>[^\\n·]{1,200}?)\\h*\\n\\h*(?<company>[^\\n·]{1,200}?) · ",
					Pattern.MULTILINE),
			// Subject: "Application Received: Associate Software Developer"
			Pattern.compile(
					"\\A(?:application (?:received|submitted|confirmation)|thank(?:s| you) for applying)\\h*[:\\-–|]\\h*(?<title>[^\\n]{1,200})$",
					Pattern.CASE_INSENSITIVE | Pattern.MULTILINE));

	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private static final Pattern LEADING_THE = Pattern.compile("^the\\s+", Pattern.CASE_INSENSITIVE);

	private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[\\s.,;:!?\"'()\\-–]+$");

	private static final Pattern LEADING_PUNCTUATION = Pattern.compile("^[\\s\"'(]+");

	/**
	 * Pronouns never appear in a company or job title; their presence means a template overreached. Case-sensitive,
	 * so "Engineer I", "IT Specialist" and "US Remote" are fine.
	 */
	private static final Pattern PRONOUN = Pattern.compile("\\b(?:[Yy]ou|[Yy]our|[Ww]e|[Oo]ur|us|they|their)\\b");

	/** A company name containing one of these is a job description the template caught instead. */
	private static final Pattern JOB_WORD = Pattern.compile("\\b(?:position|role|opening|job|internship)s?\\b",
			Pattern.CASE_INSENSITIVE);

	public EmailExtraction extract(EmailMessage email) {
		String subject = RuleClassifier.normalize(email.subject());
		String body = RuleClassifier.normalize(RuleClassifier.bodyStart(email));

		String company = null;
		String title = null;
		for (Pattern template : TEMPLATES) {
			for (String part : List.of(subject, body)) {
				Matcher m = template.matcher(part);
				while (m.find() && (company == null || title == null)) {
					if (company == null && hasGroup(template, "company")) {
						company = valid(m.group("company"), true);
					}
					if (title == null && hasGroup(template, "title")) {
						title = valid(m.group("title"), false);
					}
				}
			}
		}
		if (company == null && title != null) {
			company = Names.workdayTenant(email.fromAddress()).orElse(null);
		}
		if (company == null && title == null) {
			return EmailExtraction.NONE;
		}
		double confidence = company != null && title != null ? TEMPLATE_CONFIDENCE : 0.0;
		return new EmailExtraction(company, title, confidence);
	}

	/** The cleaned value, or null when it is missing, spans lines, is too long, or cannot be a name. */
	private static String valid(String raw, boolean company) {
		if (raw == null || raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0) {
			return null;
		}
		String value = WHITESPACE.matcher(raw).replaceAll(" ").strip();
		value = LEADING_PUNCTUATION.matcher(value).replaceFirst("");
		value = LEADING_THE.matcher(value).replaceFirst("");
		value = TRAILING_PUNCTUATION.matcher(value).replaceFirst("");
		if (value.isEmpty() || value.length() > MAX_LENGTH || PRONOUN.matcher(value).find()) {
			return null;
		}
		if (company && (!Character.isUpperCase(value.codePointAt(0)) && !Character.isDigit(value.codePointAt(0))
				|| JOB_WORD.matcher(value).find())) {
			return null;
		}
		return value;
	}

	private static boolean hasGroup(Pattern pattern, String group) {
		return pattern.namedGroups().containsKey(group);
	}

	/**
	 * Case-insensitive, with a literal space meaning any whitespace run, so template words may wrap onto the next
	 * line. Captured values are kept to one line by their own character classes.
	 */
	private static Pattern compile(String regex) {
		return Pattern.compile(regex.replace(" ", "\\s+"), Pattern.CASE_INSENSITIVE);
	}

}

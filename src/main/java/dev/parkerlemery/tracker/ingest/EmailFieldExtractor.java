package dev.parkerlemery.tracker.ingest;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Reads the company and job title out of an application confirmation with template patterns (named groups
 * {@code company} and {@code title}). Templates are tried in order over the subject, then the start of the body;
 * the first valid value for each field wins. A company no template finds may come from the sender's display name
 * in an ATS layout ("Contoso @ icims", "Contoso - Workday"), and, when a title was found, from a Workday sender's
 * tenant. Confident ({@value #TEMPLATE_CONFIDENCE}) only when both fields are found. The templates are anchored on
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

	/** Signature line: "The Contoso Talent Acquisition Team", "Contoso Recruiting Team"; never a department. */
	private static final Template SIGNATURE = new Template(Pattern.compile(
			"^\\h*(?:the\\h+)?(?<company>[^\\n]{1,80}?)(?:'s)?\\h+(?:recruiting|talent\\h+acquisition|hiring|careers|talent)\\h+team\\h*$",
			Pattern.CASE_INSENSITIVE | Pattern.MULTILINE), false, false);

	/** A word that makes a phrase a job title: "Software Engineer Intern", "Data Analyst". */
	private static final String TITLE_JOB_WORD = "(?:intern(?:ship)?|engineer|developer|analyst|scientist|co-?op|designer|programmer|specialist|technician|associate)";

	/** A captured company in body text: anything on one line except punctuation, up to {@link #COMPANY_END}. */
	private static final String COMPANY = "(?<company>[^\\n.!?,;:()]{1,200}?)" + COMPANY_END;

	/**
	 * Templates in priority order. Subject-only templates are anchored on the whole subject line; a paired
	 * template's values count only when both are valid (its title alone is too loose a guess).
	 */
	private static final List<Template> TEMPLATES = List.of(
			// Workday subject: "Contoso | Application Confirmation | Data Analyst"
			Template.subject("\\A(?<company>[^|\\n]{1,100}?)\\h*\\|\\h*application\\h+(?:confirmation|received|submitted)\\h*\\|\\h*(?<title>[^|\\n]{1,200}?)\\h*$",
					true),
			// Greenhouse subject: "Contoso | Thank you for applying, Pat!"
			Template.subject("\\A(?<company>[^|\\n]{1,100}?)\\h*\\|\\h*(?:thank(?:s|\\h+you)\\h+for\\h+(?:applying|your\\h+application)|application\\h+(?:confirmation|received|submitted))\\b",
					false),
			// Jobvite subject: "Your application for Data Analyst at Contoso Co., LLC"
			Template.subject("\\Ayour\\h+application\\h+for\\h+(?:the\\h+)?(?<title>[^\\n]{1,200}?)\\h+at\\h+(?<company>[^\\n]{1,100}?)(?:\\h+(?:has\\h+been|was|is)\\b[^\\n]*)?\\h*$",
					true),
			// iCIMS subject: "Thank You from Contoso® - Data Analyst, Summer 2027 Application"
			Template.subject("\\Athank(?:s|\\h+you)\\h+from\\h+(?<company>[^\\n]{1,100}?)\\h+[-–]\\h+(?<title>[^\\n]{1,200}?)\\h+application\\h*$",
					true),
			// Recruiter subject: "Phone Interview with Contoso- AI Solutions Intern"
			Template.subject("\\A(?![^\\n]*\\b(?:prep|tips|workshop|webinar|practice|mock)\\b)(?:(?:re|fwd?|confirmed|reminder)\\h*:\\h*)*(?:(?:phone|video|technical|virtual|onsite|on-site|final|teams|zoom)\\h+)?interview\\h+with\\h+(?<company>[^\\n\\-–|]{1,100}?)\\h*[-–|]\\h*(?<title>[^\\n]{1,200}?)\\h*$",
					true),
			// Subject: "Contoso Application Received"; never a rental, loan or school application
			Template.subject("\\A(?!(?:rental|lease|housing|loan|credit|admissions?|student|your|job)\\b)(?<company>[^\\n|:]{1,100}?)\\h+application\\h+(?:received|confirmation|submitted)\\h*[!.]?\\h*$",
					false),
			// Workday subject: "We are reviewing your application for Summer 2027 Analytics Internship"
			Template.subject("\\Awe(?:'re|\\h+are)\\h+(?:currently\\h+)?reviewing\\h+your\\h+application\\h+for\\h+(?:the\\h+)?(?<title>[^\\n]{1,200}?)\\h*$",
					false),
			// "your application to the position of Intern, IT Platforms.", "applied for the position Data Analyst with us"
			Template.text("\\b(?:application|applied|applying) (?:for|to) the (?:position|role) (?:of )?(?<title>[^\\n.!?:]{1,200}?)(?=,? with us\\b| has been\\b| was\\b|,\\h*(?:we|our|you|and)\\b|\\h*[.!?\\n]|\\z)",
					false),
			// "Your application has been received for R26560 2027 Summer Internship - Software Engineering and we will…"
			Template.text("\\byour application has been (?:received|submitted) for (?:the )?(?:[A-Z]{1,3}\\d{4,}\\h+)?(?<title>"
					+ VALUE + ")(?= and (?:we|our|you|a|one)\\b|\\h*[.!?,;\\n]|\\z)", false),
			// "…the following role: Software Engineer Intern (2026-12557) What happens next?"
			Template.text("\\bthe following (?:position|role|job|opening)(?: (?:at|with) [^\\n:]{1,100}?)?\\h*:\\h*(?!position:)(?<title>[^\\n.!?:()]{1,200}?(?:\\h*\\([^()\\n]{1,40}\\))?)(?=\\h*(?:[.!?,;\\n]|\\z)|(?<=\\)))",
					false),
			// "…apply for the following position at Contoso:"
			Template.text("\\bthe following (?:position|role|job|opening) (?:at|with) " + COMPANY, false),
			// Inline "Position: Software Engineering - Intern Job Number: JR0286834"
			new Template(Pattern.compile(
					"\\bPosition:\\h*(?<title>[^\\n:]{1,200}?)\\h+(?:Job\\h+(?:Number|ID|Code)|Req(?:uisition)?(?:\\h*(?:ID|Number|#))?|Location)\\h*:",
					Pattern.CASE_INSENSITIVE), false, false),
			// "applying for the Backend Engineer position at Lumora", "your application for our X role"
			Template.text("\\b(?:applying|applied|application) (?:for|to) (?:the |our )?(?<title>" + VALUE
					+ ") (?:position|role|opening|job)\\b(?: (?:at|with) " + COMPANY + ")?", false),
			// "your application for the Data Science Internship" (a title ending in its own job word)
			Template.text("\\b(?:applying|applied|application) (?:for|to) (?:the |our )?(?<title>" + VALUE
					+ ") internship\\b(?: (?:at|with) " + COMPANY + ")?", false),
			// "your application for Associate Software Developer has been submitted"
			Template.text("\\byour application for (?:the )?(?<title>" + VALUE
					+ ") (?:has been|was) (?:successfully )?(?:submitted|received|sent)\\b", false),
			// Greenhouse: "we received your application for Platform Engineer, and ..."
			Template.text("\\breceived your application for (?:the |our )?(?<title>[^\\n.!?,]{1,200}?)(?=\\h*(?:[.!?,;:\\n]|$)|\\h+and\\b)",
					false),
			// Ashby: "Thank you for applying to the Software Engineer, Intern at Contoso!"
			Template.text("\\b(?:applying|applied) (?:for|to) the (?<title>" + VALUE + ") at " + COMPANY, true),
			// "Thank you for applying for Intern Software Engineer (Summer 2027) at Contoso": the title must hold a job
			// word, so "applying to Contoso at our office" is not read as one.
			Template.text("\\b(?:applying|applied) (?:for|to) (?<title>[^\\n.!?]{0,150}?\\b" + TITLE_JOB_WORD
					+ "\\b[^\\n.!?]{0,80}?) at " + COMPANY, true),
			// "Thank you for your interest in the Co-op, Embedded Engineer role. … your interest in Contoso Automation."
			Template.text("\\binterest in the (?<title>[^\\n.!?:]{1,200}?) (?:position|role|opening|job)\\b[.!?]?[^\\n]{0,300}?\\binterest in (?:joining )?(?!(?-i:the)\\b)"
					+ COMPANY, true),
			// "Thank you for your interest in the Data Analyst role at Contoso". Without the company it is as likely
			// a rejection's opening ("…interest in the Backend Engineer position. After careful consideration…").
			Template.text("\\binterest in (?:the )?(?<title>" + VALUE + "),? (?:position|role|opening|job) (?:at|with) "
					+ COMPANY, true),
			// "Thank you for your interest in Cloud Software Intern (Summer 2027) at Fabrikam."
			Template.text("\\binterest in (?!(?:a|an|the|our|your|joining|working|employment|career|careers|opportunities)\\b)(?<title>"
					+ VALUE + ") at " + COMPANY, true),
			// "Thank you for applying to Lumora!", "Thank you for your interest in (joining) Lumora."; never "to the X"
			Template.text("\\b(?:thank(?:s| you) for (?:applying|your application|your interest)|applying|applied) (?:to|in|at|with) (?:joining )?(?!(?-i:the)\\b)"
					+ COMPANY, false),
			// SmartRecruiters: "Your application to Tailwind WTS has been received!"
			Template.text("\\byour application to (?<company>[^\\n.!?,;:()]{1,200}?) (?:has been|was) (?:successfully )?(?:received|submitted)\\b",
					false),
			// "We have received your application to Software Engineer Intern, Software Systems [Summer 2027]."
			Template.text("\\breceived your application to (?:the )?(?<title>[^\\n.!?]{0,150}?\\b" + TITLE_JOB_WORD
					+ "\\b[^\\n.!?]{0,80}?)(?=\\h*(?:[.!?\\n]|\\z))", false),
			// iCIMS: "Thank you very much for your recent application to T. Contoso Company." Never a location code
			// ("…application to SPR01-Springfield").
			Template.text("\\byour (?:recent )?application to (?!(?-i:the)\\b)(?<company>(?:[A-Z]\\.\\h)?[^\\n.!?,;:()\\d]{1,200}?)"
					+ COMPANY_END, false),
			// Recruiter: "would like to move you forward for the Data Analyst Intern role at Contoso"
			Template.text("\\b(?:move|moving|advance|advancing) you (?:forward )?for the (?<title>" + VALUE
					+ ") (?:position|role|opening) (?:at|with) " + COMPANY, true),
			// LinkedIn: "your application was sent to Fernway"
			Template.text("\\byour application was sent to " + COMPANY, false),
			// "a career at Contoso", "employment opportunities with Contoso", "your interest in working for Contoso"
			Template.text("\\b(?:(?:a )?career (?:opportunities )?|employment (?:opportunities )?|working )(?:at|with|for) "
					+ COMPANY, false),
			// Workday: "Job Application: Pat Example ‎- R0012345 Data Analyst on 12/07/2026"
			new Template(Pattern.compile(
					"\\bJob\\h+Application:\\h*[^\\n]{1,80}?[\\h\\x{200E}\\x{200F}]-\\h*(?:[A-Z]{1,3}\\d{4,}\\h+)?(?<title>[^\\n]{1,200}?)\\h+on\\h+\\d{1,2}/\\d{1,2}/\\d{2,4}\\b",
					Pattern.CASE_INSENSITIVE), false, false),
			// Rippling: "*Position:* Software Engineering Intern"
			new Template(Pattern.compile("^\\h*\\*?Position:\\*?\\h*(?<title>[^\\n]{1,200}?)\\h*$",
					Pattern.CASE_INSENSITIVE | Pattern.MULTILINE), false, false),
			// LinkedIn job card: a title line, then "Company · Location"
			new Template(Pattern.compile("^\\h*(?<title>[^\\n·]{1,200}?)\\h*\\n\\h*(?<company>[^\\n·]{1,200}?) · ",
					Pattern.MULTILINE), false, false),
			// Subject: "Application Received: Associate Software Developer"
			new Template(Pattern.compile(
					"\\A(?:application (?:received|submitted|confirmation|success)|thank(?:s| you) for applying)\\h*[:\\-–|]\\h*(?<title>[^\\n]{1,200})$",
					Pattern.CASE_INSENSITIVE | Pattern.MULTILINE), false, false),
			SIGNATURE);

	/**
	 * Display names that carry the employer on a shared sender: "Contoso @ icims", "Contoso - Workday", "Contoso
	 * Hiring Team", "Contoso Careers". Group {@code company}.
	 */
	private static final Pattern DISPLAY_NAME_COMPANY = Pattern.compile(
			"^(?:the\\s+)?(?<company>.+?)\\s+(?:@\\s+icims|(?:hiring|recruiting|careers)(?:\\s+team)?|talent\\s+team|talent\\s+acquisition(?:\\s+team)?)$",
			Pattern.CASE_INSENSITIVE);

	/** A Workday display name: "Contoso - Workday", "Contoso Workday". */
	private static final Pattern WORKDAY_DISPLAY_NAME = Pattern.compile("^(?<company>.+?)\\s*-?\\s*workday$",
			Pattern.CASE_INSENSITIVE);

	/** A shared mailbox's local part: only from one is a plain display name the employer's. */
	private static final Pattern MAILBOX_LOCAL_PART = Pattern.compile(
			"^(?:no-?reply|noreply|do-?not-?reply|donotreply|notifications?|careers|jobs|recruiting|talent|hiring|hr|mail)(?:[-_.+].*)?$",
			Pattern.CASE_INSENSITIVE);

	/**
	 * A department, not an employer ("Campus Recruiting Team", "Global Talent Acquisition"): the whole value, or a
	 * trailing part that is cut ("Contoso Campus" → "Contoso").
	 */
	private static final String DEPARTMENT = "(?:campus|university|early(?:\\s+(?:careers?|talent))?|global|corporate|hr|human\\s+resources|people|talent(?:\\s+acquisition)?|recruiting|student\\s+programs?)";

	private static final Pattern DEPARTMENT_ONLY = Pattern.compile("^(?:" + DEPARTMENT + "\\s*)+$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern TRAILING_DEPARTMENT = Pattern.compile("(?:\\s+" + DEPARTMENT + ")+$",
			Pattern.CASE_INSENSITIVE);

	/** A person's display name: "Pat from Contoso", "Pat Smith, Talent" (a legal-suffix comma is fine). */
	private static final Pattern PERSON_NAME = Pattern.compile("\\sfrom\\s|,(?!\\s*(?:inc|llc|ltd|corp|co)\\b\\.?)",
			Pattern.CASE_INSENSITIVE);

	/** ATS domains whose display name is the employer's name as it stands ("Contoso" via Lever). */
	private static final List<String> EMPLOYER_NAMED_SENDERS = List.of("lever.co", "ashbyhq.com", "paylocity.com",
			"ats.rippling.com", "smartrecruiters.com", "paycomonline.com", "jobvite.com");

	/** A display name that is a mailbox, not an employer. */
	private static final Pattern MAILBOX_NAME = Pattern.compile(
			"\\b(?:no-?reply|do-?not-?reply|donotreply\\w*|noreply\\w*|notifications?|mailer|workday|myworkday)\\b|@|\\.(?:com|io|co)\\b",
			Pattern.CASE_INSENSITIVE);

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

	/** A company containing one of these is a job title the template caught instead ("Software Engineer Intern"). */
	private static final Pattern TITLE_WORD = Pattern.compile(
			"\\b(?:interns?|engineer|developer|analyst|co-?op)\\b|\\b(?:summer|fall|spring|winter)\\s+20\\d\\d\\b|\\b20\\d\\d\\b",
			Pattern.CASE_INSENSITIVE);

	/** Words a template sometimes catches that are never a company or title ("applied for the position"). */
	private static final Pattern JUNK = Pattern.compile(
			"^(?:the|a|an|this|that|these|those|it|one|more than one|thank(?:s| you)(?: for applying)?|this (?:e-?mail|message)\\b.*|.*\\bintended for\\b.*|.*\\blisted (?:below|above)\\b.*)$",
			Pattern.CASE_INSENSITIVE);

	/** A title that starts with a job word is the job's description, not its title ("position listed below"). */
	private static final Pattern JOB_WORD_FIRST = Pattern.compile("^(?:position|role|job|opening|following)\\b",
			Pattern.CASE_INSENSITIVE);

	/** A plural or generic last word: "Software Engineering opportunities" names no single job. */
	private static final Pattern GENERIC_TAIL = Pattern.compile(
			"\\b(?:roles|positions|opportunities|internships|openings|programs|jobs|careers|community)$",
			Pattern.CASE_INSENSITIVE);

	/** Rejection or filler words a subject template can catch as a title ("Application Success: Unfortunately"). */
	private static final Pattern FILLER_TITLE = Pattern.compile(
			"^(?:unfortunately|regret(?:fully)?|update[sd]?|status|next steps|received|confirmed|confirmation|success(?:ful)?|submitted|thank you|thanks|important|action required)$",
			Pattern.CASE_INSENSITIVE);

	/** A lowercase article first: "a job or" is a phrase, not a title (case-sensitive: "A/B Test Engineer" is fine). */
	private static final Pattern ARTICLE_FIRST = Pattern.compile("^(?:a|an)\\s");

	/** A trailing requisition id: "( R12345 )", "(2025-0001)", "(C1234567)"; never "(Summer 2027)". */
	private static final Pattern TRAILING_REQUISITION = Pattern.compile("\\s*\\(\\s*[A-Z]{0,3}[-_]?\\d[\\d-]{3,}\\s*\\)?\\s*$");

	/** A trailing part of a company name that is not the company: "Contoso (University)", "Contoso Job Ads". */
	private static final Pattern COMPANY_NOISE_TAIL = Pattern.compile("\\s*\\([^()]*\\)\\s*$|\\s+job\\s+ads?\\s*$",
			Pattern.CASE_INSENSITIVE);

	/** A community, network, volunteer or scholarship program, not an employer: "Contoso Talent Community". */
	private static final Pattern NOT_AN_EMPLOYER_TAIL = Pattern.compile(
			"\\b(?:talent\\s+community|talent\\s+network|network|volunteers?|scholarships?|programs?)$",
			Pattern.CASE_INSENSITIVE);

	/**
	 * Workday: "Thank you for your interest in the Software Engineering Intern position." (no company named), or a
	 * rejection's run-on "…interest in the 00018341 Intern/Co-op - IT (Fall 2026) at this time we are not…".
	 */
	private static final Pattern WORKDAY_INTEREST_TITLE = compile(
			"\\binterest in the (?<title>[^\\n.!?:]{1,200}?)(?: (?:position|role)\\b|,?\\h+at this time\\b)");

	/** Trademark signs: "Contoso®". */
	private static final Pattern MARKS = Pattern.compile("[®™©]");

	public EmailExtraction extract(EmailMessage email) {
		String subject = RuleClassifier.normalize(email.subject());
		String body = RuleClassifier.normalize(RuleClassifier.bodyStart(email));

		String company = null;
		String title = null;
		for (Template template : TEMPLATES) {
			for (String part : template.subjectOnly() ? List.of(subject) : List.of(subject, body)) {
				Matcher m = template.pattern().matcher(part);
				while (m.find() && (company == null || title == null)) {
					String foundCompany = hasGroup(template.pattern(), "company") ? valid(m.group("company"), true)
							: null;
					if (template == SIGNATURE) {
						foundCompany = withoutDepartment(foundCompany);
					}
					String foundTitle = hasGroup(template.pattern(), "title") ? valid(m.group("title"), false) : null;
					if (template.paired() && (foundCompany == null || foundTitle == null)) {
						continue;
					}
					if (company == null) {
						company = foundCompany;
					}
					if (title == null) {
						title = foundTitle;
					}
				}
			}
		}
		String host = email.fromAddress() == null ? ""
				: email.fromAddress().substring(email.fromAddress().lastIndexOf('@') + 1);
		if (title == null && isUnder(host, List.of("myworkday.com", "workday.com"))) {
			// On a Workday sender this opening is a confirmation's; elsewhere it as often opens a rejection.
			Matcher m = WORKDAY_INTEREST_TITLE.matcher(body);
			if (m.find()) {
				title = valid(m.group("title"), false);
			}
		}
		if (company == null) {
			company = displayNameCompany(email.fromName(), email.fromAddress());
		}
		if (company == null && title != null) {
			company = Names.workdayTenant(email.fromAddress()).map(t -> spelledAsIn(t, subject + "\n" + body))
				.orElse(null);
		}
		if (company == null && title == null) {
			return EmailExtraction.NONE;
		}
		double confidence = company != null && title != null ? TEMPLATE_CONFIDENCE : 0.0;
		return new EmailExtraction(company, title, confidence);
	}

	/**
	 * The employer named by the sender's display name, in the layouts ATSs use ("Contoso @ icims", "Contoso -
	 * Workday", "Contoso Hiring Team"), or the whole name from an ATS that sends in the employer's name. Null for a
	 * person's or mailbox's name.
	 */
	static String displayNameCompany(String fromName, String fromAddress) {
		if (fromName == null || fromName.isBlank()) {
			return null;
		}
		String name = WHITESPACE.matcher(fromName).replaceAll(" ").strip();
		String host = fromAddress == null ? "" : fromAddress.substring(fromAddress.lastIndexOf('@') + 1);
		String raw = null;
		Matcher workday = WORKDAY_DISPLAY_NAME.matcher(name);
		Matcher named = DISPLAY_NAME_COMPANY.matcher(name);
		if (isUnder(host, List.of("myworkday.com", "workday.com")) && workday.matches()) {
			raw = workday.group("company");
		}
		else if (named.matches()) {
			raw = named.group("company");
		}
		else if (isUnder(host, EMPLOYER_NAMED_SENDERS) && fromAddress.indexOf('@') > 0
				&& MAILBOX_LOCAL_PART.matcher(fromAddress.substring(0, fromAddress.lastIndexOf('@'))).matches()) {
			raw = name;
		}
		if (raw == null || MAILBOX_NAME.matcher(raw).find() || PERSON_NAME.matcher(raw).find()) {
			return null;
		}
		return withoutDepartment(clean(raw, true, false));
	}

	/** Null for a department name, else the value with a trailing department cut ("Contoso Campus" → "Contoso"). */
	private static String withoutDepartment(String company) {
		if (company == null || DEPARTMENT_ONLY.matcher(company).matches()) {
			return null;
		}
		String cut = TRAILING_DEPARTMENT.matcher(company).replaceFirst("").strip();
		return cut.isEmpty() ? null : cut;
	}

	/** The tenant as the email spells it ("WWI" for tenant {@code wwi}), else as given. */
	private static String spelledAsIn(String tenant, String text) {
		Matcher m = Pattern.compile("(?<![\\p{Alnum}])" + Pattern.quote(tenant) + "(?![\\p{Alnum}])",
				Pattern.CASE_INSENSITIVE).matcher(text);
		while (m.find()) {
			if (Character.isUpperCase(m.group().charAt(0))) {
				return m.group();
			}
		}
		return tenant;
	}

	/** The cleaned value, or null when it is missing, spans lines, is too long, or cannot be a name. */
	private static String valid(String raw, boolean company) {
		return clean(raw, company, true);
	}

	/**
	 * The cleaned value, or null when it cannot be a name. A company from free text must start with a capital or a
	 * digit; one from a display name is the employer's own spelling ("fabrikamlabs") and need not.
	 */
	private static String clean(String raw, boolean company, boolean capitalized) {
		if (raw == null || raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0 || raw.indexOf('@') >= 0) {
			return null;
		}
		String value = WHITESPACE.matcher(MARKS.matcher(raw).replaceAll("")).replaceAll(" ").strip();
		value = LEADING_PUNCTUATION.matcher(value).replaceFirst("");
		value = LEADING_THE.matcher(value).replaceFirst("");
		if (!company) {
			value = TRAILING_REQUISITION.matcher(value).replaceFirst("");
		}
		else {
			value = COMPANY_NOISE_TAIL.matcher(value).replaceFirst("");
			if (NOT_AN_EMPLOYER_TAIL.matcher(value).find()) {
				return null;
			}
		}
		String trimmed = TRAILING_PUNCTUATION.matcher(value).replaceFirst("");
		// Keep a closing parenthesis that closes one in the value: "Data Analyst (Summer 2027)".
		if (trimmed.chars().filter(c -> c == '(').count() > trimmed.chars().filter(c -> c == ')').count()
				&& value.substring(trimmed.length()).indexOf(')') >= 0) {
			trimmed = trimmed + ")";
		}
		value = trimmed;
		if (value.isEmpty() || value.length() > MAX_LENGTH || PRONOUN.matcher(value).find()
				|| JUNK.matcher(value).matches()) {
			return null;
		}
		if (company && (capitalized && !Character.isUpperCase(value.codePointAt(0))
				&& !Character.isDigit(value.codePointAt(0)) || JOB_WORD.matcher(value).find()
				|| TITLE_WORD.matcher(value).find())) {
			return null;
		}
		if (!company && (JOB_WORD_FIRST.matcher(value).find() || ARTICLE_FIRST.matcher(value).find()
				|| !startsLikeAName(value)
				|| GENERIC_TAIL.matcher(value).find() || FILLER_TITLE.matcher(value).matches())) {
			return null;
		}
		return value;
	}

	/** Starts with a capital or digit, or its first word holds a capital ("iOS Developer", "eCommerce Analyst"). */
	private static boolean startsLikeAName(String value) {
		int first = value.codePointAt(0);
		if (Character.isUpperCase(first) || Character.isDigit(first)) {
			return true;
		}
		int end = value.indexOf(' ');
		String firstWord = end < 0 ? value : value.substring(0, end);
		return firstWord.codePoints().anyMatch(Character::isUpperCase);
	}

	private static boolean isUnder(String host, List<String> domains) {
		String h = host.toLowerCase(java.util.Locale.ROOT);
		return domains.stream().anyMatch(d -> h.equals(d) || h.endsWith("." + d));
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

	/**
	 * A template pattern. {@code subjectOnly}: tried on the subject alone. {@code paired}: its company and title
	 * count only when both are valid.
	 */
	private record Template(Pattern pattern, boolean subjectOnly, boolean paired) {

		/** Over the subject only; case-insensitive, spaces as written. */
		static Template subject(String regex, boolean paired) {
			return new Template(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), true, paired);
		}

		/** Over subject and body, by {@link EmailFieldExtractor#compile}. */
		static Template text(String regex, boolean paired) {
			return new Template(compile(regex), false, paired);
		}

	}

}

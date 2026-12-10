package dev.parkerlemery.tracker.ingest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** String and domain helpers for matching emails to companies and job titles. */
final class Names {

	/** Applicant tracking systems and job sites: their mail is about a job, but the domain names no employer. */
	private static final Set<String> JOB_SITE_DOMAINS = Set.of("greenhouse.io", "greenhouse-mail.io", "lever.co",
			"hire.lever.co", "ashbyhq.com", "smartrecruiters.com", "icims.com", "jobvite.com", "workablemail.com",
			"linkedin.com", "indeed.com", "indeedemail.com", "hackerrank.com", "codesignal.com", "taleo.net",
			"workable.com", "successfactors.com", "successfactors.eu", "teamtailor.com", "recruitee.com",
			"applytojob.com", "breezy.hr", "jazzhr.com", "icims.eu", "adp.com", "ats.rippling.com", "paylocity.com",
			"paycomonline.com");

	/** Personal mail providers: the domain names no employer. */
	private static final Set<String> MAIL_PROVIDER_DOMAINS = Set.of("gmail.com", "outlook.com", "yahoo.com",
			"icloud.com", "me.com", "hotmail.com", "live.com", "proton.me", "protonmail.com", "aol.com", "msn.com");

	/** Scheduling and meeting services: their invites concern a job, but the domain names no employer. */
	private static final Set<String> SCHEDULING_DOMAINS = Set.of("calendly.com", "goodtime.io", "zoom.us");

	private static final String WORKDAY_DOMAIN = "myworkday.com";

	private static final Set<String> LEGAL_SUFFIXES = Set.of("inc", "llc", "ltd", "corp", "corporation", "co",
			"company", "gmbh", "plc");

	/** Second-level labels under a country code that are not the registrant's name ({@code co} in {@code acme.co.uk}). */
	private static final Set<String> COUNTRY_SECOND_LEVELS = Set.of("co", "com", "org", "net", "ac", "gov", "edu");

	/** A trailing legal suffix with the punctuation and spacing before it ({@code ", Inc."}). */
	private static final Pattern TRAILING_LEGAL_SUFFIX = Pattern.compile(
			"[\\s,]+(?:" + String.join("|", LEGAL_SUFFIXES) + ")\\.?\\s*$", Pattern.CASE_INSENSITIVE);

	/** Title words written several ways, mapped to one spelling. */
	private static final Map<String, String> TITLE_WORDS = Map.of("sr", "senior", "jr", "junior", "ii", "2", "iii",
			"3");

	private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^\\p{Alnum}]+", Pattern.UNICODE_CHARACTER_CLASS);

	private Names() {
	}

	/** A comparison key for a company name: lowercase, no trailing legal suffix, letters and digits only. */
	static String companyKey(String name) {
		List<String> words = words(name);
		if (words.size() > 1 && LEGAL_SUFFIXES.contains(words.getLast())) {
			words = words.subList(0, words.size() - 1);
		}
		return String.join("", words);
	}

	/**
	 * The company key a sender's address points to, or empty when its domain names no employer (an ATS, a job
	 * site or a mail provider). A Workday address gives its tenant ({@code acme.wd5.myworkday.com} → {@code acme}).
	 */
	static Optional<String> senderCompanyKey(String fromAddress) {
		return domainOf(fromAddress).flatMap(Names::hostKey);
	}

	/**
	 * The company key of a stored company domain, which may have been typed as a website
	 * ({@code https://www.squareup.com/careers} → {@code squareup}).
	 */
	static Optional<String> domainKey(String domain) {
		if (domain == null || domain.isBlank()) {
			return Optional.empty();
		}
		String host = domain.strip().toLowerCase(Locale.ROOT).replaceFirst("^[a-z][a-z0-9+.-]*://", "");
		host = host.replaceFirst("^[^@/]*@", "").replaceFirst("[/:?#].*$", "");
		return hostKey(host);
	}

	/** Whether the sender is an applicant tracking system or job site (including any Workday tenant). */
	static boolean isJobSiteSender(String fromAddress) {
		return domainOf(fromAddress)
			.map(host -> isUnder(host, JOB_SITE_DOMAINS) || isUnder(host, Set.of(WORKDAY_DOMAIN)))
			.orElse(false);
	}

	/**
	 * The tenant of a Workday sender, title-cased for display, or empty for any other sender. Workday writes from
	 * a tenant subdomain ({@code acme.wd5.myworkday.com} → {@code Acme}) or from the tenant's own address on the
	 * apex domain ({@code acme@myworkday.com} → {@code Acme}); a no-reply address there names no tenant.
	 */
	static Optional<String> workdayTenant(String fromAddress) {
		Optional<String> host = domainOf(fromAddress);
		Optional<String> label;
		if (host.filter(h -> h.endsWith("." + WORKDAY_DOMAIN)).isPresent()) {
			label = host.map(h -> h.substring(0, h.indexOf('.')));
		}
		else if (host.filter(WORKDAY_DOMAIN::equals).isPresent()) {
			String local = fromAddress.substring(0, fromAddress.lastIndexOf('@')).strip().toLowerCase(Locale.ROOT);
			int plus = local.indexOf('+');
			label = Optional.of(plus >= 0 ? local.substring(0, plus) : local)
				.filter(l -> !NO_REPLY_LOCAL_PART.matcher(l).matches());
		}
		else {
			label = Optional.empty();
		}
		return label.flatMap(Names::alphanumericKey)
			.map(key -> Character.toUpperCase(key.charAt(0)) + key.substring(1));
	}

	/** Local parts that name a mailbox, not a Workday tenant. */
	private static final Pattern NO_REPLY_LOCAL_PART = Pattern
		.compile("(?:do-?not-?reply|no-?reply|notifications?|workday|mailer|admin)[\\w.-]*");

	/** Whether {@code text} contains {@code phrase} as whole words, ignoring case and spacing between words. */
	static boolean containsPhrase(String text, String phrase) {
		if (text == null || phrase == null || phrase.isBlank()) {
			return false;
		}
		String body = Arrays.stream(phrase.strip().split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
		Pattern pattern = Pattern.compile("(?<![\\p{Alnum}])" + body + "(?![\\p{Alnum}])",
				Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
		return pattern.matcher(text).find();
	}

	/**
	 * Whether two job titles name the same job: equal word sequences, or one sequence inside the other.
	 * {@code Sr}/{@code Jr} mean senior/junior, {@code II}/{@code III} mean 2/3, and words may be joined or split
	 * ({@code Front-end}, {@code Front end} and {@code Frontend} are the same), but a match never ends inside a word.
	 */
	static boolean titlesMatch(String a, String b) {
		List<String> left = titleWords(a);
		List<String> right = titleWords(b);
		if (left.isEmpty() || right.isEmpty()) {
			return false;
		}
		return containsJoined(left, right) || containsJoined(right, left);
	}

	/** The number of normalized words in a title. */
	static int titleWordCount(String title) {
		return titleWords(title).size();
	}

	/** Whether two job titles have the same words (after the same normalization as {@link #titlesMatch}). */
	static boolean titlesEqual(String a, String b) {
		List<String> left = titleWords(a);
		return !left.isEmpty() && String.join("", left).equals(String.join("", titleWords(b)));
	}

	/**
	 * Whether {@code outer} is {@code inner} plus only a requisition id, season, year, location or parenthetical
	 * ("R0003986 Data Analyst (Summer 2027) - Austin, TX" is "Data Analyst"; "Data Analyst - Mobile" is not).
	 */
	static boolean titleWithin(String inner, String outer) {
		if (inner == null || outer == null) {
			return false;
		}
		String core = outer;
		for (Pattern noise : TITLE_NOISE) {
			core = noise.matcher(core).replaceAll(" ");
		}
		return titlesEqual(inner, core);
	}

	/** The parts of a title {@link #titleWithin} ignores, removed in this order. */
	private static final List<Pattern> TITLE_NOISE = List.of(Pattern.compile("\\([^()]*\\)|\\[[^\\[\\]]*\\]"),
			Pattern.compile("\\s*[-\u2013,|]\\s*(?:remote|hybrid|on-?site|\\p{Lu}[\\w.]*(?:\\s+\\p{Lu}[\\w.]*)*,\\s*\\p{Lu}{2})\\s*$",
					Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\b[A-Za-z]{0,3}-?\\d{3,}[\\d-]*\\b"),
			Pattern.compile("\\b(?:summer|fall|spring|winter|autumn)\\b|\\b20\\d\\d\\b", Pattern.CASE_INSENSITIVE));

	/** Whether {@code inner}'s letters appear in {@code outer}'s, starting and ending on {@code outer}'s word breaks. */
	private static boolean containsJoined(List<String> outer, List<String> inner) {
		String joinedOuter = String.join("", outer);
		String joinedInner = String.join("", inner);
		Set<Integer> breaks = new HashSet<>();
		int position = 0;
		breaks.add(position);
		for (String word : outer) {
			position += word.length();
			breaks.add(position);
		}
		for (int start = joinedOuter.indexOf(joinedInner); start >= 0; start = joinedOuter.indexOf(joinedInner,
				start + 1)) {
			if (breaks.contains(start) && breaks.contains(start + joinedInner.length())) {
				return true;
			}
		}
		return false;
	}

	private static List<String> titleWords(String title) {
		return words(title).stream().map(word -> TITLE_WORDS.getOrDefault(word, word)).toList();
	}

	/**
	 * The sender domain's own registrable label, whatever kind of site it is ({@code linkedin.com} gives
	 * {@code linkedin}). Unlike {@link #senderCompanyKey} it does not skip job sites or mail providers.
	 */
	static Optional<String> siteKey(String fromAddress) {
		return domainOf(fromAddress).flatMap(Names::registrableKey);
	}

	/** The name with a trailing legal suffix and its punctuation dropped ({@code "Stripe, Inc."} → {@code "Stripe"}). */
	static String withoutLegalSuffix(String name) {
		if (name == null) {
			return null;
		}
		String stripped = TRAILING_LEGAL_SUFFIX.matcher(name).replaceFirst("").strip();
		return words(stripped).isEmpty() ? name : stripped;
	}

	private static Optional<String> hostKey(String host) {
		if (isUnder(host, JOB_SITE_DOMAINS) || isUnder(host, MAIL_PROVIDER_DOMAINS)
				|| isUnder(host, SCHEDULING_DOMAINS) || host.equals(WORKDAY_DOMAIN)) {
			return Optional.empty();
		}
		if (isUnder(host, Set.of(WORKDAY_DOMAIN))) {
			return alphanumericKey(host.substring(0, host.indexOf('.')));
		}
		return registrableKey(host);
	}

	private static Optional<String> registrableKey(String host) {
		List<String> labels = List.of(host.split("\\.", -1));
		if (labels.size() < 2 || labels.stream().anyMatch(String::isEmpty)) {
			return Optional.empty();
		}
		int registrable = labels.size() - 2;
		if (labels.getLast().length() == 2 && labels.size() >= 3
				&& COUNTRY_SECOND_LEVELS.contains(labels.get(registrable))) {
			registrable--;
		}
		return alphanumericKey(labels.get(registrable));
	}

	private static Optional<String> alphanumericKey(String label) {
		String key = NON_ALPHANUMERIC.matcher(label).replaceAll("");
		return key.isEmpty() ? Optional.empty() : Optional.of(key);
	}

	private static Optional<String> domainOf(String address) {
		if (address == null) {
			return Optional.empty();
		}
		int at = address.lastIndexOf('@');
		if (at < 0 || at == address.length() - 1) {
			return Optional.empty();
		}
		return Optional.of(address.substring(at + 1).strip().toLowerCase(Locale.ROOT));
	}

	private static boolean isUnder(String host, Set<String> domains) {
		return domains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
	}

	private static List<String> words(String text) {
		if (text == null) {
			return new ArrayList<>();
		}
		List<String> words = new ArrayList<>();
		for (String word : NON_ALPHANUMERIC.split(text.toLowerCase(Locale.ROOT))) {
			if (!word.isEmpty()) {
				words.add(word);
			}
		}
		return words;
	}

}

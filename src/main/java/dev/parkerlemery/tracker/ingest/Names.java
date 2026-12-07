package dev.parkerlemery.tracker.ingest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** String and domain helpers for matching emails to companies and job titles. */
final class Names {

	/** Applicant tracking systems and job sites: their mail is about a job, but the domain names no employer. */
	private static final Set<String> JOB_SITE_DOMAINS = Set.of("greenhouse.io", "greenhouse-mail.io", "lever.co",
			"hire.lever.co", "ashbyhq.com", "smartrecruiters.com", "icims.com", "jobvite.com", "workablemail.com",
			"linkedin.com", "indeed.com", "indeedemail.com", "hackerrank.com", "codesignal.com");

	/** Personal mail providers: the domain names no employer. */
	private static final Set<String> MAIL_PROVIDER_DOMAINS = Set.of("gmail.com", "outlook.com", "yahoo.com");

	private static final String WORKDAY_DOMAIN = "myworkday.com";

	private static final Set<String> LEGAL_SUFFIXES = Set.of("inc", "llc", "ltd", "corp", "corporation", "co",
			"company", "gmbh", "plc");

	/** Second-level labels under a country code that are not the registrant's name ({@code co} in {@code acme.co.uk}). */
	private static final Set<String> COUNTRY_SECOND_LEVELS = Set.of("co", "com", "org", "net", "ac", "gov", "edu");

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

	/** Whether two job titles name the same job: equal word sequences, or one sequence inside the other. */
	static boolean titlesMatch(String a, String b) {
		List<String> left = words(a);
		List<String> right = words(b);
		if (left.isEmpty() || right.isEmpty()) {
			return false;
		}
		return left.size() >= right.size() ? Collections.indexOfSubList(left, right) >= 0
				: Collections.indexOfSubList(right, left) >= 0;
	}

	private static Optional<String> hostKey(String host) {
		if (isUnder(host, JOB_SITE_DOMAINS) || isUnder(host, MAIL_PROVIDER_DOMAINS)) {
			return Optional.empty();
		}
		List<String> labels = List.of(host.split("\\."));
		if (labels.size() < 2 || labels.stream().anyMatch(String::isEmpty)) {
			return Optional.empty();
		}
		String label;
		if (isUnder(host, Set.of(WORKDAY_DOMAIN))) {
			label = labels.getFirst();
		}
		else {
			int registrable = labels.size() - 2;
			String tld = labels.getLast();
			if (tld.length() == 2 && labels.size() >= 3 && COUNTRY_SECOND_LEVELS.contains(labels.get(registrable))) {
				registrable--;
			}
			label = labels.get(registrable);
		}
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

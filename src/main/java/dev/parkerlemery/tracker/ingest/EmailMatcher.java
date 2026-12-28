package dev.parkerlemery.tracker.ingest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

/**
 * Links an email to one of the owner's applications. Companies are tried level by level (sender domain,
 * display name, subject, start of the body); the first level naming any company decides, then the job title
 * picks between that company's applications. Pure: the caller supplies the candidates.
 */
@Component
public class EmailMatcher {

	static final int BODY_CHARS = 2000;

	/**
	 * The title of an application created from a confirmation that names no role (ruling M2-R21). It matches any
	 * title at its company, and a later email's real title may replace it.
	 */
	public static final String PLACEHOLDER_TITLE = "Role not stated in email";

	/** Company keys shorter than this ("X") are too likely to appear by chance, so free text never names them. */
	static final int MIN_TEXT_KEY_LENGTH = 3;

	/** Levels from this index on (subject, body) are free-text mentions, weaker than the extracted company. */
	private static final int FIRST_FREE_TEXT_LEVEL = 2;

	public MatchResult match(EmailMessage email, EmailExtraction extraction, DetectedStatus status,
			List<MatchCandidate> candidates) {
		EmailExtraction found = extraction == null ? EmailExtraction.NONE : extraction;
		Map<String, List<MatchCandidate>> companies = new LinkedHashMap<>();
		for (MatchCandidate candidate : candidates) {
			String key = Names.companyKey(candidate.companyName());
			if (!key.isEmpty()) {
				companies.computeIfAbsent(key, k -> new ArrayList<>()).add(candidate);
			}
		}

		Optional<String> senderKey = Names.senderCompanyKey(email.fromAddress());
		String body = email.bodyText() == null ? null
				: email.bodyText().substring(0, Math.min(BODY_CHARS, email.bodyText().length()));
		// A sender at a company we do not track writes about that company; its free text naming one of ours
		// ("please block 30 minutes") is chance, so only its display name may still name a company.
		boolean freeTextAllowed = senderKey.isEmpty()
				|| companies.entrySet().stream().anyMatch(e -> matchesSender(senderKey.get(), e.getKey(), e.getValue()));
		// A job site's display name ("LinkedIn Job Alerts") names the site, not an employer.
		Optional<String> siteKey = Names.isJobSiteSender(email.fromAddress()) ? Names.siteKey(email.fromAddress())
				: Optional.empty();
		List<Predicate<String>> levels = List.of(
				key -> senderKey.isPresent() && matchesSender(senderKey.get(), key, companies.get(key)),
				key -> !siteKey.equals(Optional.of(key)) && named(email.fromName(), key, companies.get(key), found, true),
				key -> freeTextAllowed && named(email.subject(), key, companies.get(key), found, false),
				key -> freeTextAllowed && named(body, key, companies.get(key), found, false));

		List<String> hits = List.of();
		int hitLevel = 0;
		for (; hitLevel < levels.size(); hitLevel++) {
			hits = companies.keySet().stream().filter(levels.get(hitLevel)).toList();
			if (!hits.isEmpty()) {
				break;
			}
		}
		if (hits.isEmpty()) {
			return MatchResult.none();
		}
		if (hits.size() > 1) {
			List<String> hitKeys = hits;
			return MatchResult.ambiguous(candidates.stream()
				.filter(c -> hitKeys.contains(Names.companyKey(c.companyName())))
				.map(MatchCandidate::applicationId)
				.toList());
		}

		String hit = hits.getFirst();
		String extractedKey = Names.companyKey(found.company());
		if (hitLevel >= FIRST_FREE_TEXT_LEVEL && !extractedKey.isEmpty() && !extractedKey.contains(hit)
				&& !hit.contains(extractedKey)) {
			// A mere mention lost to the extractor's reading of a different company: that company is more
			// specific if we track it, and otherwise the email is about a company we do not track. Sender and
			// display-name hits are stronger evidence than the extraction and are never overridden.
			if (!companies.containsKey(extractedKey)) {
				return MatchResult.none();
			}
			hit = extractedKey;
		}

		List<MatchCandidate> apps = companies.get(hit);
		List<MatchCandidate> placeholders = apps.stream().filter(c -> isPlaceholder(c.title())).toList();
		String title = found.title();
		if (title != null && !title.isBlank()) {
			// Among several applications, one whose title is only part of the email's ("Software Engineer Intern" in
			// "Software Engineer Intern - Mobile") is another job, unless the rest is a req id, season or location.
			List<MatchCandidate> titled = apps.stream()
				.filter(c -> !isPlaceholder(c.title()) && Names.titlesMatch(c.title(), title))
				.filter(c -> apps.size() == 1 || !isStrictlyInside(c.title(), title)
						|| Names.titleWithin(c.title(), title))
				.toList();
			if (titled.size() == 1) {
				return MatchResult.matched(titled.getFirst().applicationId());
			}
			if (titled.size() > 1) {
				// Overlapping titles ("Software Engineer Intern", "Software Engineer Summer Intern"): the one whose
				// title is the email's, or else the only one inside it ("R0003986 Software Engineer Intern").
				Optional<MatchCandidate> exact = only(titled, c -> Names.titlesEqual(c.title(), title))
					.or(() -> only(titled, c -> Names.titleWithin(c.title(), title)));
				return exact.map(c -> MatchResult.matched(c.applicationId()))
					.orElseGet(() -> MatchResult.ambiguous(ids(titled)));
			}
			// An application whose role was never stated matches any role at its company (ruling M2-R21).
			if (placeholders.size() == 1) {
				return MatchResult.matched(placeholders.getFirst().applicationId());
			}
			// A confirmation for an unknown role at a known company is a new application, not one of these.
			return status == DetectedStatus.APPLIED ? MatchResult.none() : MatchResult.ambiguous(ids(apps));
		}
		if (apps.size() == 1) {
			return MatchResult.matched(apps.getFirst().applicationId());
		}
		// No title was read: the one application whose title the subject or body names as a job ("the Data Analyst
		// role", "your application for R123 Data Analyst"), if exactly one is. Single words ("our Analyst openings")
		// are too likely to be incidental.
		List<MatchCandidate> named = apps.stream()
			.filter(c -> !isPlaceholder(c.title()) && c.title() != null && c.title().strip().split("\\s+").length >= 2
					&& (namedAsJob(email.subject(), c.title()) || namedAsJob(body, c.title())))
			.toList();
		List<MatchCandidate> longest = named.stream()
			.filter(c -> named.stream()
				.noneMatch(o -> o != c && !Names.titlesEqual(o.title(), c.title()) && Names.titleWithin(c.title(), o.title())))
			.toList();
		return longest.size() == 1 ? MatchResult.matched(longest.getFirst().applicationId())
				: MatchResult.ambiguous(ids(apps));
	}

	/** Whether {@code text} names {@code title} in a job context. */
	private static boolean namedAsJob(String text, String title) {
		if (text == null) {
			return false;
		}
		String words = java.util.Arrays.stream(title.strip().split("\\s+"))
			.map(java.util.regex.Pattern::quote)
			.collect(java.util.stream.Collectors.joining("\\s+"));
		String reqId = "(?:[A-Za-z]{0,3}-?\\d{3,}\\s+)?";
		return java.util.regex.Pattern.compile("(?:\\b(?:the|for|to|as)\\s+" + reqId + words
				+ "\\s+(?:role|position|internship|opening|job)\\b|\\bapplication\\s+(?:for|to)\\s+(?:the\\s+)?" + reqId
				+ words + "(?![\\p{Alnum}]))", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
	}

	/**
	 * Whether the email's sender address or display name (not its subject or body) names this application's company:
	 * the two strongest levels of {@link #match}.
	 */
	public boolean namedBySender(EmailMessage email, EmailExtraction extraction, long applicationId,
			List<MatchCandidate> candidates) {
		EmailExtraction found = extraction == null ? EmailExtraction.NONE : extraction;
		String key = candidates.stream()
			.filter(c -> c.applicationId() == applicationId)
			.map(c -> Names.companyKey(c.companyName()))
			.findFirst()
			.orElse("");
		if (key.isEmpty()) {
			return false;
		}
		List<MatchCandidate> apps = candidates.stream().filter(c -> Names.companyKey(c.companyName()).equals(key)).toList();
		Optional<String> senderKey = Names.senderCompanyKey(email.fromAddress());
		if (senderKey.isPresent() && matchesSender(senderKey.get(), key, apps)) {
			return true;
		}
		Optional<String> siteKey = Names.isJobSiteSender(email.fromAddress()) ? Names.siteKey(email.fromAddress())
				: Optional.empty();
		return !siteKey.equals(Optional.of(key)) && named(email.fromName(), key, apps, found, true);
	}

	/** Whether the application's title sits strictly inside the email's (the email's has more words). */
	private static boolean isStrictlyInside(String appTitle, String emailTitle) {
		return Names.titlesMatch(appTitle, emailTitle) && !Names.titlesEqual(appTitle, emailTitle)
				&& !Names.titleWithin(emailTitle, appTitle) && Names.titleWordCount(emailTitle) > Names.titleWordCount(appTitle);
	}

	/** Whether an application's title is the {@link #PLACEHOLDER_TITLE}. */
	static boolean isPlaceholder(String title) {
		return PLACEHOLDER_TITLE.equalsIgnoreCase(title == null ? null : title.strip());
	}

	private static Optional<MatchCandidate> only(List<MatchCandidate> apps, Predicate<MatchCandidate> test) {
		List<MatchCandidate> hits = apps.stream().filter(test).toList();
		return hits.size() == 1 ? Optional.of(hits.getFirst()) : Optional.empty();
	}

	private static boolean matchesSender(String senderKey, String companyKey, List<MatchCandidate> apps) {
		return senderKey.equals(companyKey) || apps.stream()
			.map(c -> Names.domainKey(c.companyDomain()))
			.anyMatch(domainKey -> domainKey.filter(senderKey::equals).isPresent());
	}

	/** Whether {@code text} names the company, by one of its stored names or by the extracted name. */
	private static boolean named(String text, String companyKey, List<MatchCandidate> apps,
			EmailExtraction extraction, boolean shortKeysAllowed) {
		if (text == null || (!shortKeysAllowed && companyKey.length() < MIN_TEXT_KEY_LENGTH)) {
			return false;
		}
		boolean byName = apps.stream()
			.anyMatch(c -> Names.containsPhrase(text, c.companyName())
					|| Names.containsPhrase(text, Names.withoutLegalSuffix(c.companyName())));
		boolean byExtraction = extraction.company() != null
				&& companyKey.equals(Names.companyKey(extraction.company()))
				&& Names.containsPhrase(text, extraction.company());
		return byName || byExtraction;
	}

	private static List<Long> ids(List<MatchCandidate> apps) {
		return apps.stream().map(MatchCandidate::applicationId).toList();
	}

}

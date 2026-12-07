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
		String title = found.title();
		if (title != null && !title.isBlank()) {
			List<MatchCandidate> titled = apps.stream().filter(c -> Names.titlesMatch(c.title(), title)).toList();
			if (titled.size() == 1) {
				return MatchResult.matched(titled.getFirst().applicationId());
			}
			if (titled.size() > 1) {
				return MatchResult.ambiguous(ids(titled));
			}
			// A confirmation for an unknown role at a known company is a new application, not one of these.
			return status == DetectedStatus.APPLIED ? MatchResult.none() : MatchResult.ambiguous(ids(apps));
		}
		return apps.size() == 1 ? MatchResult.matched(apps.getFirst().applicationId())
				: MatchResult.ambiguous(ids(apps));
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

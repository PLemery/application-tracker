package dev.parkerlemery.tracker.ingest;

import java.util.List;

/**
 * Which application an email belongs to: exactly one ({@code MATCHED}, with its id), several that the owner
 * must choose between ({@code AMBIGUOUS}, with their ids), or none.
 */
public record MatchResult(Kind kind, Long applicationId, List<Long> candidateIds) {

	public enum Kind {

		MATCHED, AMBIGUOUS, NONE

	}

	public MatchResult {
		candidateIds = List.copyOf(candidateIds);
	}

	public static MatchResult matched(long applicationId) {
		return new MatchResult(Kind.MATCHED, applicationId, List.of(applicationId));
	}

	public static MatchResult ambiguous(List<Long> candidateIds) {
		return new MatchResult(Kind.AMBIGUOUS, null, candidateIds);
	}

	public static MatchResult none() {
		return new MatchResult(Kind.NONE, null, List.of());
	}

}

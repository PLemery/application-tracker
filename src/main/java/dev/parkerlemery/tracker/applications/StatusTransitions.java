package dev.parkerlemery.tracker.applications;

import static dev.parkerlemery.tracker.applications.ApplicationStatus.APPLIED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.GHOSTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.INTERVIEW;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OA;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.OFFER;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.REJECTED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.SAVED;
import static dev.parkerlemery.tracker.applications.ApplicationStatus.WITHDRAWN;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The allowed status moves, copied from the README's "Stages and allowed transitions" table. */
public final class StatusTransitions {

	private static final Map<ApplicationStatus, Set<ApplicationStatus>> ALLOWED = new EnumMap<>(
			ApplicationStatus.class);

	static {
		ALLOWED.put(SAVED, EnumSet.of(APPLIED, WITHDRAWN));
		ALLOWED.put(APPLIED, EnumSet.of(OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN));
		ALLOWED.put(OA, EnumSet.of(INTERVIEW, REJECTED, GHOSTED, WITHDRAWN));
		ALLOWED.put(INTERVIEW, EnumSet.of(OFFER, REJECTED, GHOSTED, WITHDRAWN));
		ALLOWED.put(GHOSTED, EnumSet.of(OA, INTERVIEW, OFFER, REJECTED));
		ALLOWED.put(OFFER, EnumSet.of(WITHDRAWN));
		ALLOWED.put(REJECTED, EnumSet.noneOf(ApplicationStatus.class));
		ALLOWED.put(WITHDRAWN, EnumSet.noneOf(ApplicationStatus.class));
		ALLOWED.replaceAll((from, to) -> Collections.unmodifiableSet(to));
	}

	private StatusTransitions() {
	}

	public static Set<ApplicationStatus> allowedFrom(ApplicationStatus from) {
		return ALLOWED.get(from);
	}

	public static boolean isAllowed(ApplicationStatus from, ApplicationStatus to) {
		return allowedFrom(from).contains(to);
	}

}

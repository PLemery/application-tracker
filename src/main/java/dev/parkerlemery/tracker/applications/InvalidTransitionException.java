package dev.parkerlemery.tracker.applications;

import dev.parkerlemery.tracker.common.ConflictException;

/** A status move not in {@link StatusTransitions}; mapped to 409. */
public class InvalidTransitionException extends ConflictException {

	public InvalidTransitionException(ApplicationStatus from, ApplicationStatus to) {
		super("Can't move from " + from.label() + " to " + to.label());
	}

}

package dev.parkerlemery.tracker.auth;

import dev.parkerlemery.tracker.common.ConflictException;

public class EmailAlreadyRegisteredException extends ConflictException {

	public EmailAlreadyRegisteredException() {
		super("An account with this email already exists");
	}

}

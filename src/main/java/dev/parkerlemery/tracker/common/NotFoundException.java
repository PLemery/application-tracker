package dev.parkerlemery.tracker.common;

public class NotFoundException extends RuntimeException {

	public NotFoundException(String resource) {
		super(resource + " not found");
	}

}

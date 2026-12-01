package com.gtog.event.domain.model;

public class InvalidResponseOptionException extends GuestResponseException {
	public InvalidResponseOptionException() { super("Select one or more distinct response options belonging to this event"); }
}

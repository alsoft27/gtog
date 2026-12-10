package com.gtog.event.domain.model;

public class GuestIdentityConflictException extends EventDomainException {
	public enum Reason { AUTHENTICATION_REQUIRED, ALREADY_LINKED, ALREADY_PARTICIPATING, ACCOUNT_UNAVAILABLE }

	private final Reason reason;

	public GuestIdentityConflictException(Reason reason) {
		super("Guest identity conflict");
		this.reason = reason;
	}

	public Reason reason() { return reason; }
}

package com.gtog.event.domain.model;

public class ResponseResetConfirmationRequiredException extends EventDomainException {
	private final long affectedResponses;

	public ResponseResetConfirmationRequiredException(long affectedResponses) {
		super("Changing the schedule removes existing responses; confirm to proceed");
		this.affectedResponses = affectedResponses;
	}

	public long affectedResponses() { return affectedResponses; }
}

package com.gtog.event.domain.model;

public class StartTimeRequiredForVisibilityException extends EventDomainException {
	public StartTimeRequiredForVisibilityException() {
		super("HOURS_BEFORE requires a start time for a fixed-date event");
	}
}

package com.gtog.event.domain.model;

public class StaleScheduleException extends GuestResponseException {
	public StaleScheduleException() { super("Event schedule changed; reload the invitation before responding"); }
}

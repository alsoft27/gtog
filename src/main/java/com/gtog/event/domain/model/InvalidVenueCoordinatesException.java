package com.gtog.event.domain.model;

public class InvalidVenueCoordinatesException extends EventDomainException {
	public InvalidVenueCoordinatesException() { super("Venue coordinates are out of range"); }
}

package com.gtog.event.domain.model;

// El alta competidora se resuelve al releer en otra transacción.
public class ParticipantAccountRaceException extends RuntimeException {
	public ParticipantAccountRaceException() { super("Participant account changed concurrently"); }
}

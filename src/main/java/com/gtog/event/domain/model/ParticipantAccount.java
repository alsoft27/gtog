package com.gtog.event.domain.model;

public record ParticipantAccount(GuestAccountLink link, String name, boolean active) {
	@Override public String toString() { return "ParticipantAccount[redacted]"; }
}

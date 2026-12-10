package com.gtog.event.application;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort.Key;

record GuestParticipation(Event event, Guest guest) {
	static GuestParticipation find(EventRepositoryPort events, String eventId, String userId) {
		return of(events.findParticipation(eventId, userId).orElseThrow(InvitationNotFoundException::new), userId);
	}

	static GuestParticipation of(Event event, String userId) {
		if (event.getStatus() == EventStatus.DRAFT) { throw new InvitationNotFoundException(); }
		return event.getGuests().stream()
				.filter(guest -> guest.getAccountLink() != null && userId.equals(guest.getAccountLink().userId()))
				.findFirst().map(guest -> new GuestParticipation(event, guest)).orElseThrow(InvitationNotFoundException::new);
	}

	Key responseKey() { return new Key(event.getId(), guest.getToken()); }
}

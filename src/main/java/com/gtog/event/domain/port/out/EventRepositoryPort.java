package com.gtog.event.domain.port.out;

import java.util.List;
import java.util.Optional;

import com.gtog.event.domain.model.Event;

public interface EventRepositoryPort {

	Event insert(Event event);

	Event updateExisting(Event event);

	boolean deleteOwned(String eventId, String hostId);

	boolean fenceDependentWrite(Event event);

	Optional<Event> findById(String id);

	Optional<Event> findByGuestToken(String token);

	List<Event> findByHostId(String hostId);

	Optional<Event> findParticipation(String eventId, String userId);

	List<Event> findParticipations(String userId);
}

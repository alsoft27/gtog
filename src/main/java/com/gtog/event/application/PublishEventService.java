package com.gtog.event.application;

import org.springframework.stereotype.Service;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventNotFoundException;
import com.gtog.event.domain.port.in.PublishEventUseCase;
import com.gtog.event.domain.port.out.AutomaticInvitationQueuePort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.PublicInvitationTokenGeneratorPort;

@Service
public class PublishEventService implements PublishEventUseCase {

	private final EventRepositoryPort eventRepositoryPort;
	private final PublicInvitationTokenGeneratorPort tokens;
	private final AutomaticInvitationQueuePort invitations;

	public PublishEventService(EventRepositoryPort eventRepositoryPort, PublicInvitationTokenGeneratorPort tokens,
			AutomaticInvitationQueuePort invitations) {
		this.eventRepositoryPort = eventRepositoryPort;
		this.tokens = tokens;
		this.invitations = invitations;
	}

	@Override
	public Event publish(String hostId, String eventId) {
		Event event = eventRepositoryPort.findById(eventId)
				.orElseThrow(() -> new EventNotFoundException(eventId));
		if (!event.getHostId().equals(hostId)) {
			throw new EventNotFoundException(eventId);
		}
		event.publish(tokens);
		var published = eventRepositoryPort.updateExisting(event);
		invitations.afterConfirmedWrite(hostId, eventId, published.getStatus(), published.getGuests());
		return published;
	}
}

package com.gtog.event.application;

import com.gtog.event.domain.model.EventNotFoundException;
import com.gtog.event.domain.port.in.DeleteEventUseCase;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseCleanupPort;
import org.springframework.stereotype.Service;

@Service
class DeleteEventService implements DeleteEventUseCase {
	private final EventRepositoryPort events;
	private final GuestResponseCleanupPort responses;
	private final EventCommentRepositoryPort comments;
	private final EventConsistencyPort consistency;

	DeleteEventService(EventRepositoryPort events, GuestResponseCleanupPort responses,
			EventCommentRepositoryPort comments, EventConsistencyPort consistency) {
		this.events = events;
		this.responses = responses;
		this.comments = comments;
		this.consistency = consistency;
	}

	@Override
	public void delete(String hostId, String eventId) {
		consistency.write(() -> {
			if (!events.deleteOwned(eventId, hostId)) { throw new EventNotFoundException(eventId); }
			responses.deleteByEventId(eventId);
			comments.deleteByEventId(eventId);
			return null;
		});
	}
}

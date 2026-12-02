package com.gtog.event.application;

import java.time.Clock;
import org.springframework.stereotype.Service;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventConcurrentModificationException;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.model.InvitationView;
import com.gtog.event.domain.model.ResponseCommentRemovedException;
import com.gtog.event.domain.port.in.RecordGuestResponseCommand;
import com.gtog.event.domain.port.in.RecordGuestResponseUseCase;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;

@Service
public class RecordGuestResponseService implements RecordGuestResponseUseCase {
	private final EventRepositoryPort events;
	private final GuestResponseRepositoryPort responses;
	private final Clock clock;
	private final EventConsistencyPort consistency;

	public RecordGuestResponseService(EventRepositoryPort events, GuestResponseRepositoryPort responses, Clock clock,
			EventConsistencyPort consistency) {
		this.events = events;
		this.responses = responses;
		this.clock = clock;
		this.consistency = consistency;
	}

	@Override
	public InvitationView recordResponse(RecordGuestResponseCommand command) {
		return consistency.write(() -> recordCurrentResponse(command));
	}

	private InvitationView recordCurrentResponse(RecordGuestResponseCommand command) {
		Event event = events.findByGuestToken(command.token()).orElseThrow(InvitationNotFoundException::new);
		if (event.getStatus() == EventStatus.DRAFT) { throw new InvitationNotFoundException(); }
		Guest guest = event.getGuests().stream().filter(g -> g.getToken().equals(command.token())).findFirst()
				.orElseThrow(InvitationNotFoundException::new);
		var now = clock.instant();
		event.requireScheduleVersion(command.scheduleVersion());
		GuestResponse response = GuestResponse.create(event, command.token(), command.responseOptionIds(), command.email(), now);
		if (command.legacyCommentProvided()) { throw new ResponseCommentRemovedException(); }
		if (!events.fenceGuestResponse(event)) { throw new EventConcurrentModificationException(); }
		// Nunca consultar existencia antes de insertar: el indice unico decide quien gana la carrera.
		GuestResponse stored = event.responseAcceptancePolicy(now).allowResponseChange() ? responses.upsert(response) : responses.insert(response);
		return InvitationViewFactory.create(event, guest, now, stored);
	}
}

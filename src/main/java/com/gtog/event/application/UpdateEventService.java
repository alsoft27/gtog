package com.gtog.event.application;

import java.time.Clock;
import org.springframework.stereotype.Service;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventNotFoundException;
import com.gtog.event.domain.model.ResponseResetConfirmationRequiredException;
import com.gtog.event.domain.port.in.UpdateEventCommand;
import com.gtog.event.domain.port.in.UpdateEventUseCase;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;

@Service
public class UpdateEventService implements UpdateEventUseCase {

	private final EventRepositoryPort eventRepositoryPort;
	private final GuestResponseRepositoryPort responses;
	private final EventConsistencyPort consistency;
	private final Clock clock;

	public UpdateEventService(EventRepositoryPort eventRepositoryPort, GuestResponseRepositoryPort responses,
			EventConsistencyPort consistency, Clock clock) {
		this.eventRepositoryPort = eventRepositoryPort;
		this.responses = responses;
		this.consistency = consistency;
		this.clock = clock;
	}

	@Override
	public Event update(UpdateEventCommand command) {
		Event event = eventRepositoryPort.findById(command.eventId())
				.orElseThrow(() -> new EventNotFoundException(command.eventId()));
		if (!event.getHostId().equals(command.hostId())) {
			throw new EventNotFoundException(command.eventId());
		}
		boolean rescheduled = event.edit(command.edit(), command.deadlineProvided(), clock.instant());
		if (!rescheduled) { return eventRepositoryPort.updateExisting(event); }
		return consistency.write(() -> {
			// Guardar primero toma el mismo bloqueo que adquiere el registro de una respuesta.
			Event saved = eventRepositoryPort.updateExisting(event);
			long affected = responses.countFixedDateResponses(event.getId());
			if (affected > 0) {
				if (!command.confirmResponseReset()) { throw new ResponseResetConfirmationRequiredException(affected); }
				responses.deleteFixedDateResponses(event.getId());
			}
			return saved;
		});
	}
}

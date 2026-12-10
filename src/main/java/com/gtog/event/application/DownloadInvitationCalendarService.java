package com.gtog.event.application;

import java.time.Clock;
import org.springframework.stereotype.Service;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.InvitationCalendarData;
import com.gtog.event.domain.model.InvitationCalendarNotAvailableException;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.port.in.DownloadInvitationCalendarUseCase;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.InvitationCalendarRendererPort;

@Service
public class DownloadInvitationCalendarService implements DownloadInvitationCalendarUseCase {
	private final EventRepositoryPort events;
	private final GuestResponseRepositoryPort responses;
	private final InvitationCalendarRendererPort renderer;
	private final Clock clock;
	private final EventConsistencyPort consistency;

	public DownloadInvitationCalendarService(EventRepositoryPort events, GuestResponseRepositoryPort responses,
			InvitationCalendarRendererPort renderer, Clock clock, EventConsistencyPort consistency) {
		this.events = events;
		this.responses = responses;
		this.renderer = renderer;
		this.clock = clock;
		this.consistency = consistency;
	}

	@Override
	public byte[] downloadCalendar(String token) {
		return renderer.render(consistency.snapshot(() -> calendarData(token)));
	}

	@Override
	public byte[] downloadParticipationCalendar(String eventId, String userId) {
		return renderer.render(consistency.snapshot(() -> {
			var part = GuestParticipation.find(events, eventId, userId);
			return calendarData(part.event(), part.guest());
		}));
	}

	private InvitationCalendarData calendarData(String token) {
		Event event = events.findByGuestToken(token).orElseThrow(InvitationNotFoundException::new);
		if (event.getStatus() == EventStatus.DRAFT) { throw new InvitationNotFoundException(); }
		Guest guest = event.getGuests().stream().filter(candidate -> candidate.getToken().equals(token))
				.findFirst().orElseThrow(InvitationNotFoundException::new);
		return calendarData(event, guest);
	}

	private InvitationCalendarData calendarData(Event event, Guest guest) {
		var unavailable = InvitationCalendarNotAvailableException.forEvent(event.getEventType(), event.getStatus());
		if (unavailable != null) { throw unavailable; }
		var now = clock.instant();
		var view = InvitationAnswers.view(responses, event, guest, now);
		// Comparte exactamente el filtrado del JSON; el renderizador nunca recibe el acceso oculto completo.
		return new InvitationCalendarData(event.getId(), view.title(), view.description(), view.fixedDates(),
				view.timeZone(), view.venue(), view.onlineAccess() == null ? null : view.onlineAccess().url(), now);
	}
}

package com.gtog.event.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.gtog.event.domain.model.ParticipationDetail;
import com.gtog.event.domain.model.ParticipationSummary;
import com.gtog.event.domain.model.ParticipationSummary.ResponseStatus;
import com.gtog.event.domain.port.in.GetParticipationsUseCase;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort.OwnAnswer;
import com.gtog.event.domain.port.out.HostNamesPort;
import org.springframework.stereotype.Service;

@Service
class GetParticipationsService implements GetParticipationsUseCase {
	private final EventRepositoryPort events;
	private final GuestResponseRepositoryPort responses;
	private final EventConsistencyPort consistency;
	private final HostNamesPort hostNames;
	private final Clock clock;

	GetParticipationsService(EventRepositoryPort events, GuestResponseRepositoryPort responses,
			EventConsistencyPort consistency, HostNamesPort hostNames, Clock clock) {
		this.events = events;
		this.responses = responses;
		this.consistency = consistency;
		this.hostNames = hostNames;
		this.clock = clock;
	}

	@Override
	public List<ParticipationSummary> list(String userId) {
		return consistency.snapshot(() -> {
			var participations = events.findParticipations(userId).stream()
					.map(event -> GuestParticipation.of(event, userId)).toList();
			if (participations.isEmpty()) { return List.of(); }
			var keys = participations.stream().map(GuestParticipation::responseKey).collect(Collectors.toSet());
			var answers = responses.findOwnAnswers(keys);
			var names = hostNames.findNames(participations.stream().map(part -> part.event().getHostId()).collect(Collectors.toSet()));
			var now = clock.instant();
			return participations.stream().map(part -> summarize(part, names.get(part.event().getHostId()),
					answers.get(part.responseKey()), now)).toList();
		});
	}

	@Override
	public ParticipationDetail get(String eventId, String userId) {
		return consistency.snapshot(() -> {
			var part = GuestParticipation.find(events, eventId, userId);
			var view = InvitationAnswers.view(responses, part.event(), part.guest(), clock.instant());
			return new ParticipationDetail(eventId, hostNames.findNames(Set.of(part.event().getHostId()))
					.get(part.event().getHostId()), view);
		});
	}

	private ParticipationSummary summarize(GuestParticipation part, String name, OwnAnswer answer, Instant now) {
		var event = part.event();
		var fixed = answer == null ? null : answer.fixed();
		var availability = answer == null ? null : InvitationAnswers.currentAvailability(event, answer);
		var view = InvitationViewFactory.create(event, part.guest(), now, fixed, availability);
		var status = view.myResponse() == null && view.myAvailability() == null ? ResponseStatus.PENDING : ResponseStatus.ANSWERED;
		return new ParticipationSummary(event.getId(), view.title(), name, view.eventType(), view.modality(), view.status(),
				view.timeZone(), view.fixedDates(), view.startsAtInstant(), view.endsAtInstant(), view.responseDeadline(),
				view.scheduleVersion(), view.datePoll(), view.responseOptions(), status, view.myResponse(), view.myAvailability(),
				view.canRespond(), view.canChangeResponse());
	}
}

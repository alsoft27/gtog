package com.gtog.event.application;

import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;

import com.gtog.event.domain.model.DatePollSchedule;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.model.GuestAvailability;
import com.gtog.event.domain.model.GuestAvailabilityResponse;
import com.gtog.event.domain.model.InvitationView;
import com.gtog.event.domain.model.PollResults;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort.OwnAnswer;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;

final class InvitationAnswers {
	private InvitationAnswers() {}

	static Set<String> tokens(GuestResponseRepositoryPort responses, Event event) {
		if (event.getSchedule() instanceof DatePollSchedule poll) {
			return responses.findAvailabilityTokens(event.getId(), poll.pollRevision());
		}
		return responses.findByEventIds(Set.of(event.getId())).stream()
				.map(GuestResponse::guestToken).collect(Collectors.toSet());
	}

	static boolean hasAnswer(GuestResponseRepositoryPort responses, Event event, Guest guest) {
		if (event.getSchedule() instanceof DatePollSchedule poll) {
			return responses.findAvailability(event.getId(), guest.getToken(), poll.pollRevision()).isPresent();
		}
		return responses.find(event.getId(), guest.getToken()).isPresent();
	}
	static InvitationView view(GuestResponseRepositoryPort responses, Event event, Guest guest, Instant now) {
		String token = guest.getToken();
		if (event.getSchedule() instanceof DatePollSchedule poll) {
			if (event.pollResultsVisible(now)) {
				var round = GuestAvailabilityResponse.currentByToken(event, poll,
						responses.findAvailabilityByEventIds(Set.of(event.getId())));
				return InvitationViewFactory.create(event, guest, now, null, round.get(token), PollResults.from(event, poll, round));
			}
			var availability = responses.findAvailability(event.getId(), token, poll.pollRevision()).orElse(null);
			return InvitationViewFactory.create(event, guest, now, null, availability);
		}
		return InvitationViewFactory.create(event, guest, now, responses.find(event.getId(), token).orElse(null));
	}

	static GuestAvailability currentAvailability(Event event, OwnAnswer answer) {
		if (event.getSchedule() instanceof DatePollSchedule poll && answer.availability() != null
				&& answer.availability().pollRevision() == poll.pollRevision()) {
			return answer.availability();
		}
		return null;
	}

}

package com.gtog.event.domain.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public record ParticipationSummary(String eventId, String title, String hostName, EventType eventType, Modality modality,
		EventStatus status, String timeZone, FixedDateFields fixedDates, Instant startsAtInstant, Instant endsAtInstant,
		LocalDateTime responseDeadline, Long scheduleVersion, DatePollView datePoll, List<InvitationView.Option> responseOptions,
		ResponseStatus responseStatus, InvitationView.MyResponse myResponse, InvitationView.MyAvailability myAvailability,
		boolean canRespond, boolean canChangeResponse) {
	public enum ResponseStatus { PENDING, ANSWERED }
}

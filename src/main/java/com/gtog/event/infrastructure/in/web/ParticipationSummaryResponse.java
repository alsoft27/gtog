package com.gtog.event.infrastructure.in.web;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.EventType;
import com.gtog.event.domain.model.Modality;
import com.gtog.event.domain.model.ParticipationSummary;
import com.gtog.event.domain.model.ParticipationSummary.ResponseStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ParticipationSummaryResponse(String eventId, String title,
		@JsonInclude(JsonInclude.Include.ALWAYS) @Schema(description = "Nombre actual, o null si falta el perfil") String hostName,
		EventType eventType, Modality modality, EventStatus status, String timeZone,
		LocalDate startDate, LocalTime startTime, LocalDate endDate, LocalTime endTime,
		Instant startsAtInstant, Instant endsAtInstant, LocalDateTime responseDeadline,
		Long scheduleVersion, PublicDatePollResponse datePoll, List<InvitationResponse.Option> responseOptions,
		ResponseStatus responseStatus, InvitationResponse.MyResponse myResponse, InvitationResponse.MyAvailability myAvailability,
		boolean canRespond, boolean canChangeResponse) {
	static ParticipationSummaryResponse from(ParticipationSummary summary) {
		var dates = summary.fixedDates();
		return new ParticipationSummaryResponse(summary.eventId(), summary.title(), summary.hostName(), summary.eventType(),
				summary.modality(), summary.status(), summary.timeZone(), dates == null ? null : dates.startDate(),
				dates == null ? null : dates.startTime(), dates == null ? null : dates.endDate(), dates == null ? null : dates.endTime(),
				summary.startsAtInstant(), summary.endsAtInstant(), summary.responseDeadline(), summary.scheduleVersion(),
				PublicDatePollResponse.from(summary.datePoll()), InvitationResponse.options(summary.responseOptions()),
				summary.responseStatus(), InvitationResponse.myResponse(summary.myResponse()),
				InvitationResponse.myAvailability(summary.myAvailability()), summary.canRespond(), summary.canChangeResponse());
	}
}

package com.gtog.event.infrastructure.in.web;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.gtog.event.domain.port.in.WriteParticipationUseCase.Result;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ParticipationReceipt(String invitationPath, Answer response) {
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Answer(List<String> responseOptionIds, List<String> candidateDateIds, Long pollRevision) {}

	static ParticipationReceipt from(Result result) {
		var response = result.response();
		var availability = result.availability();
		return new ParticipationReceipt(result.guestToken() == null ? null : "/r/" + result.guestToken(),
				response == null ? new Answer(null, availability.candidateDateIds(), availability.pollRevision())
						: new Answer(response.responseOptionIds(), null, null));
	}

	@Override public String toString() { return "ParticipationReceipt[redacted]"; }
}

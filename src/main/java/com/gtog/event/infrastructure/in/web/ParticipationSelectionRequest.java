package com.gtog.event.infrastructure.in.web;

import java.util.List;

import com.gtog.event.domain.port.in.WriteParticipationUseCase.Selection;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Schema(description = "Elige un único bloque: responseOptionIds y scheduleVersion para FIXED_DATE, "
		+ "o pollRevision y candidateDateIds para DATE_POLL. Una lista de candidatas vacía es una respuesta.")
public record ParticipationSelectionRequest(Long scheduleVersion, List<String> responseOptionIds, Long pollRevision,
		List<String> candidateDateIds) {
	Selection toDomain() {
		boolean fixed = scheduleVersion != null || responseOptionIds != null;
		boolean poll = pollRevision != null || candidateDateIds != null;
		if (fixed == poll) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
		return fixed ? new Selection.FixedDate(scheduleVersion, responseOptionIds, false)
				: new Selection.DatePoll(pollRevision, candidateDateIds);
	}
}

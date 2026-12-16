package com.gtog.event.infrastructure.in.web;

import com.gtog.shared.operational.infrastructure.OperationalControl;
import static com.gtog.shared.operational.Operation.*;
import java.util.List;

import com.gtog.event.domain.port.in.DownloadInvitationCalendarUseCase;
import com.gtog.event.domain.port.in.GetParticipationsUseCase;
import com.gtog.event.domain.port.in.WriteParticipationUseCase;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/participations")
@Tag(name = "Participations")
class ParticipationController {
	private final GetParticipationsUseCase queries;
	private final WriteParticipationUseCase participation;
	private final DownloadInvitationCalendarUseCase calendar;

	ParticipationController(GetParticipationsUseCase queries, WriteParticipationUseCase participation,
			DownloadInvitationCalendarUseCase calendar) {
		this.queries = queries;
		this.participation = participation;
		this.calendar = calendar;
	}

	@GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Lista las participaciones vinculadas a la sesión", security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "200", description = "Participaciones propias y respuesta vigente")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	ResponseEntity<List<ParticipationSummaryResponse>> listParticipations(@AuthenticationPrincipal AuthenticatedUser principal) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
				queries.list(principal.getUserId()).stream().map(ParticipationSummaryResponse::from).toList());
	}

	@GetMapping(value = "/{eventId}", produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Consulta una participación propia", description = "Incluye votos de la ronda vigente solo después del plazo de la consulta.",
			security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "200", description = "Vista personal de la participación")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "404", description = "Participación no disponible")
	ResponseEntity<ParticipationDetailResponse> getParticipation(@PathVariable String eventId, @AuthenticationPrincipal AuthenticatedUser principal) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
				ParticipationDetailResponse.from(queries.get(eventId, principal.getUserId())));
	}

	@PutMapping(value = "/{eventId}/response", produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Registra o modifica una respuesta propia",
			security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "200", description = "Participación con la respuesta actualizada")
	@ApiResponse(responseCode = "400", description = "Entrada ausente, ilegible o con selectores mezclados")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "404", description = "Participación no disponible")
	@ApiResponse(responseCode = "409", description = "Tipo, estado, plazo, edición o revisión incompatibles")
	@ApiResponse(responseCode = "422", description = "Selección inválida")
	@OperationalControl(PARTICIPATION_RESPONSE)
	ResponseEntity<ParticipationDetailResponse> respondParticipation(@PathVariable String eventId,
			@AuthenticationPrincipal AuthenticatedUser principal, @RequestBody ParticipationSelectionRequest request) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ParticipationDetailResponse.from(
				participation.respond(eventId, principal.getUserId(), request.toDomain())));
	}

	@GetMapping(value = "/{eventId}/calendar", produces = "text/calendar")
	@Operation(summary = "Descarga el calendario de una participación", security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "200", description = "Archivo event.ics",
			content = @Content(mediaType = "text/calendar", schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "404", description = "Participación no disponible")
	@ApiResponse(responseCode = "409", description = "Calendario no disponible por estado o tipo de evento")
	ResponseEntity<byte[]> getParticipationCalendar(@PathVariable String eventId, @AuthenticationPrincipal AuthenticatedUser principal) {
		return InvitationCalendarResponse.from(calendar.downloadParticipationCalendar(eventId, principal.getUserId()));
	}
}

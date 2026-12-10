package com.gtog.event.infrastructure.in.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import java.nio.charset.StandardCharsets;
import com.gtog.event.domain.port.in.DownloadInvitationCalendarUseCase;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import com.gtog.event.domain.port.in.WriteParticipationUseCase;
import com.gtog.event.domain.model.GuestIdentityPolicy;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gtog.event.domain.port.in.GetInvitationUseCase;

@RestController
@RequestMapping("/api/invitations")
@Tag(name = "Invitations", description = "Consulta publica del invitado mediante su credencial de enlace")
public class InvitationController {

	private final GetInvitationUseCase getInvitation;
	private final WriteParticipationUseCase participation;
	private final DownloadInvitationCalendarUseCase downloadCalendar;

	public InvitationController(GetInvitationUseCase getInvitation, WriteParticipationUseCase participation,
			DownloadInvitationCalendarUseCase downloadCalendar) {
		this.getInvitation = getInvitation;
		this.participation = participation;
		this.downloadCalendar = downloadCalendar;
	}

	@Operation(summary = "Consulta una invitacion", description = "Sin sesion ni CSRF. Publicado, cancelado y finalizado "
			+ "devuelven 200. Borrador y token desconocido devuelven el mismo 404. Solo un evento publicado "
			+ "puede mostrar acceso online o registrar la primera apertura. DATE_POLL muestra candidatas y revisión. Tras vencer el plazo, el GET personal incluye los votos de la ronda vigente. Cache-Control: no-store.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Vista de invitación sin contactos ni tokens"),
			@ApiResponse(responseCode = "404", description = "Invitacion no disponible",
					content = @Content(schema = @Schema(implementation = ProblemDetail.class))) })
	@GetMapping("/{token}")
	public ResponseEntity<InvitationResponse> get(@Parameter(description = "Credencial del enlace individual") @PathVariable String token) {
		return ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(InvitationResponse.from(getInvitation.getInvitation(token)));
	}

	@Operation(summary = "Registra o sustituye las opciones elegidas en fecha fija", description = "Solo PUBLISHED, "
			+ "hasta el plazo inclusive y antes del fin. El PUT sustituye todas las selecciones. Los cambios requieren permiso. DATE_POLL devuelve 409; la disponibilidad se incorpora por separado. El correo opcional resuelve la identidad. Requiere CSRF si hay sesión.")
	@ApiResponses({
		@ApiResponse(responseCode = "200", description = "Invitación propia o acuse sin datos privados",
			content = @Content(schema = @Schema(oneOf = {InvitationResponse.class, ParticipationReceipt.class}))),
		@ApiResponse(responseCode = "401", description = "PARTICIPANT_AUTHENTICATION_REQUIRED"),
		@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido"),
		@ApiResponse(responseCode = "400", description = "JSON inválido o ambos formatos de selección presentes", content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
		@ApiResponse(responseCode = "404", description = "Invitacion no disponible", content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
		@ApiResponse(responseCode = "409", description = "Estado, tipo, plazo, fin, cambios no permitidos o STALE_SCHEDULE", content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
		@ApiResponse(responseCode = "422", description = "Selección inválida, correo inválido o campo comment retirado", content = @Content(schema = @Schema(implementation = ProblemDetail.class))) })
	@PutMapping("/{token}/response")
	public ResponseEntity<?> respond(@PathVariable String token, @RequestBody RecordGuestResponseRequest request,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return write(token, principal, request.email(), new WriteParticipationUseCase.Selection.FixedDate(
				request.scheduleVersion(), request.selectedOptionIds(), request.legacyCommentProvided()));
	}

	@Operation(summary = "Registra disponibilidad para la ronda actual", description = "Solo DATE_POLL publicado dentro del plazo. Requiere CSRF si hay sesión. Una lista vacía indica ninguna candidata.")
	@ApiResponses({
		@ApiResponse(responseCode = "200", description = "Invitación propia o acuse sin datos privados",
			content = @Content(schema = @Schema(oneOf = {InvitationResponse.class, ParticipationReceipt.class}))),
		@ApiResponse(responseCode = "401", description = "PARTICIPANT_AUTHENTICATION_REQUIRED"),
		@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido"),
		@ApiResponse(responseCode = "400", description = "JSON inválido"),
		@ApiResponse(responseCode = "404", description = "Invitación no disponible"),
		@ApiResponse(responseCode = "409", description = "Tipo, estado, plazo, ronda o cambio no permitido"),
		@ApiResponse(responseCode = "422", description = "Revisión o candidatas inválidas") })
	@PutMapping("/{token}/availability")
	public ResponseEntity<?> availability(@PathVariable String token, @RequestBody RecordAvailabilityRequest request,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return write(token, principal, request.email(), new WriteParticipationUseCase.Selection.DatePoll(
				request.pollRevision(), request.candidateDateIds()));
	}

	private ResponseEntity<?> write(String token, AuthenticatedUser principal, String email,
			WriteParticipationUseCase.Selection selection) {
		var result = participation.write(new WriteParticipationUseCase.Command(new GuestIdentityPolicy.Access(token, null, null),
				ParticipationSession.from(principal), null, email, null, selection));
		Object body = result.invitation() == null ? ParticipationReceipt.from(result) : InvitationResponse.from(result.invitation());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	@Operation(summary = "Descarga el calendario del evento", description = "Publico, sin sesion ni CSRF. Archivo iCalendar "
			+ "con la zona del evento y enlace online solo si es visible para el invitado. CANCELLED devuelve 409; FINISHED con fecha fija, 200. DATE_POLL sin fecha definitiva devuelve 409. "
			+ "Borrador y token desconocido producen el mismo 404. No registra una apertura. Cache-Control: no-store.")
	@ApiResponses({
		@ApiResponse(responseCode = "200", description = "Archivo event.ics",
				content = @Content(mediaType = "text/calendar", schema = @Schema(type = "string", format = "binary"))),
		@ApiResponse(responseCode = "404", description = "Invitacion no disponible",
				content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
		@ApiResponse(responseCode = "409", description = "Evento cancelado o sin fecha definitiva",
				content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))) })
	@GetMapping(value = "/{token}/calendar", produces = "text/calendar")
	public ResponseEntity<byte[]> calendar(@PathVariable String token) {
		return ResponseEntity.ok().contentType(new MediaType("text", "calendar", StandardCharsets.UTF_8))
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("event.ics").build().toString())
				.cacheControl(CacheControl.noStore()).body(downloadCalendar.downloadCalendar(token));
	}
}

package com.gtog.event.infrastructure.in.web;

import java.net.URI;
import java.util.List;

import com.gtog.event.domain.model.GuestIdentityPolicy;
import com.gtog.event.domain.port.in.PreviewPublicInvitationUseCase;
import com.gtog.event.domain.port.in.WriteParticipationUseCase;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/invitations/join/{joinToken}")
@Tag(name = "Invitations")
public class PublicJoinController {
	private final PreviewPublicInvitationUseCase preview;
	private final WriteParticipationUseCase participation;
	private final PublicJoinCookie cookie;

	public PublicJoinController(PreviewPublicInvitationUseCase preview, WriteParticipationUseCase participation,
			PublicJoinCookie cookie) {
		this.preview = preview;
		this.participation = participation;
		this.cookie = cookie;
	}

	public record Request(String name, String email, String phone, Selection response) {
		@Override public String toString() { return "PublicJoinRequest[redacted]"; }
	}
	public record Selection(Long scheduleVersion, List<String> responseOptionIds, Long pollRevision,
			List<String> candidateDateIds) {
		WriteParticipationUseCase.Selection toDomain() {
			boolean fixed = scheduleVersion != null || responseOptionIds != null;
			boolean poll = pollRevision != null || candidateDateIds != null;
			if (fixed == poll) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
			return fixed ? new WriteParticipationUseCase.Selection.FixedDate(scheduleVersion, responseOptionIds, false)
					: new WriteParticipationUseCase.Selection.DatePoll(pollRevision, candidateDateIds);
		}
	}

	@GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Vista previa para inscribirse y responder", description = "Distingue cupo y ventana de respuesta.")
	@ApiResponse(responseCode = "404", description = "Enlace desconocido, desactivado, revocado o borrador")
	public ResponseEntity<PublicJoinPreviewResponse> get(@PathVariable String joinToken, HttpServletRequest request) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
				PublicJoinPreviewResponse.from(preview.preview(joinToken, cookie.read(request, joinToken))));
	}

	@PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Registra el alta y la respuesta en una operación",
			description = "El correo es opcional. Actualizar una participación existente no consume plazas. Requiere CSRF si hay sesión.")
	@ApiResponse(responseCode = "201", description = "Alta con respuesta, credencial nueva y cookie HttpOnly")
	@ApiResponse(responseCode = "200", description = "Respuesta de una participación existente")
	@ApiResponse(responseCode = "401", description = "PARTICIPANT_AUTHENTICATION_REQUIRED")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "409", description = "Conflicto de estado, identidad, revisión o cupo")
	public ResponseEntity<ParticipationReceipt> post(@PathVariable String joinToken, @RequestBody Request body,
			HttpServletRequest request, @AuthenticationPrincipal AuthenticatedUser principal) {
		if (body.response() == null) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
		var result = participation.write(new WriteParticipationUseCase.Command(
				new GuestIdentityPolicy.Access(null, joinToken, cookie.read(request, joinToken)), ParticipationSession.from(principal),
				body.name(), body.email(), body.phone(), body.response().toDomain()));
		var builder = result.created() ? ResponseEntity.created(URI.create("/api/invitations/join/" + joinToken))
				.header(HttpHeaders.SET_COOKIE, cookie.create(joinToken, result.guestToken()).toString()) : ResponseEntity.ok();
		return builder.cacheControl(CacheControl.noStore()).body(ParticipationReceipt.from(result));
	}
}

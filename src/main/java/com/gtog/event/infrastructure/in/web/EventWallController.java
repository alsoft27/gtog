package com.gtog.event.infrastructure.in.web;

import com.gtog.shared.operational.infrastructure.OperationalControl;
import static com.gtog.shared.operational.Operation.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import com.gtog.event.domain.port.in.EventWallUseCase;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort.Position;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class EventWallController {
	private final EventWallUseCase wall;

	EventWallController(EventWallUseCase wall) { this.wall = wall; }

	@Operation(summary = "Consulta el muro como anfitrión")
	@GetMapping("/api/events/{id}/comments")
	ResponseEntity<EventCommentPageResponse> listHost(@PathVariable String id,
			@AuthenticationPrincipal AuthenticatedUser principal,
			@RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
		return list(host(id, principal), cursor, limit);
	}

	@Operation(summary = "Consulta el muro con el token individual")
	@GetMapping("/api/invitations/{token}/comments")
	ResponseEntity<EventCommentPageResponse> listGuest(@PathVariable String token,
			@RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return list(invitation(token, principal), cursor, limit);
	}

	@Operation(summary = "Publica en el muro como anfitrión")
	@ApiResponse(responseCode = "201", description = "Comentario publicado")
	@ApiResponse(responseCode = "200", description = "Reintento de la misma publicación")
	@PostMapping("/api/events/{id}/comments")
	@OperationalControl(COMMENT_PUBLICATION)
	ResponseEntity<EventCommentResponse> postHost(@PathVariable String id,
			@AuthenticationPrincipal AuthenticatedUser principal, @RequestHeader("Idempotency-Key") String key,
			@RequestBody EventCommentRequest request) {
		return publish(host(id, principal), key, request, "/api/events/" + id + "/comments/");
	}

	@Operation(summary = "Publica en el muro con el token individual",
			description = "Una cuenta activa vinculada exige su propia sesión. Toda escritura con sesión exige CSRF.")
	@ApiResponse(responseCode = "401", description = "PARTICIPANT_AUTHENTICATION_REQUIRED")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "201", description = "Comentario publicado")
	@ApiResponse(responseCode = "200", description = "Reintento de la misma publicación")
	@PostMapping("/api/invitations/{token}/comments")
	@OperationalControl(COMMENT_PUBLICATION)
	ResponseEntity<EventCommentResponse> postGuest(@PathVariable String token, @RequestHeader("Idempotency-Key") String key,
			@RequestBody EventCommentRequest request, @AuthenticationPrincipal AuthenticatedUser principal) {
		return publish(invitation(token, principal), key, request, "comments/");
	}

	@Operation(summary = "El anfitrión puede moderar cualquier comentario de su evento")
	@ApiResponse(responseCode = "204", description = "Comentario eliminado")
	@DeleteMapping("/api/events/{id}/comments/{commentId}")
	ResponseEntity<Void> deleteHost(@PathVariable String id, @PathVariable String commentId,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return delete(host(id, principal), commentId);
	}

	@Operation(summary = "El invitado puede eliminar un comentario propio",
			description = "Una cuenta activa vinculada exige su propia sesión. Toda escritura con sesión exige CSRF.")
	@ApiResponse(responseCode = "401", description = "PARTICIPANT_AUTHENTICATION_REQUIRED")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "204", description = "Comentario eliminado")
	@DeleteMapping("/api/invitations/{token}/comments/{commentId}")
	ResponseEntity<Void> deleteGuest(@PathVariable String token, @PathVariable String commentId,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return delete(invitation(token, principal), commentId);
	}

	@Operation(summary = "Consulta el muro de una participación propia", tags = "Participations",
			security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "200", description = "Página del muro")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "404", description = "Participación no disponible")
	@GetMapping("/api/participations/{eventId}/comments")
	ResponseEntity<EventCommentPageResponse> listParticipationComments(@PathVariable String eventId,
			@AuthenticationPrincipal AuthenticatedUser principal,
			@RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
		return list(new EventWallUseCase.Participation(eventId, principal.getUserId()), cursor, limit);
	}

	@Operation(summary = "Publica con la identidad del invitado vinculado", tags = "Participations",
			security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "201", description = "Comentario publicado")
	@ApiResponse(responseCode = "200", description = "Reintento de la misma publicación")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "404", description = "Participación no disponible")
	@ApiResponse(responseCode = "409", description = "Muro de solo lectura o conflicto de idempotencia")
	@ApiResponse(responseCode = "429", description = "Límite de frecuencia compartido con el enlace individual")
	@PostMapping("/api/participations/{eventId}/comments")
	@OperationalControl(COMMENT_PUBLICATION)
	ResponseEntity<EventCommentResponse> postParticipationComment(@PathVariable String eventId,
			@AuthenticationPrincipal AuthenticatedUser principal, @RequestHeader("Idempotency-Key") String key,
			@RequestBody EventCommentRequest request) {
		return publish(new EventWallUseCase.Participation(eventId, principal.getUserId()), key, request,
				"/api/participations/" + eventId + "/comments/");
	}

	@Operation(summary = "Elimina un comentario propio de la participación", tags = "Participations",
			security = @SecurityRequirement(name = "session"))
	@ApiResponse(responseCode = "204", description = "Comentario eliminado")
	@ApiResponse(responseCode = "401", description = "Autenticación requerida")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@ApiResponse(responseCode = "404", description = "Participación o comentario no disponibles")
	@ApiResponse(responseCode = "409", description = "Muro de solo lectura")
	@DeleteMapping("/api/participations/{eventId}/comments/{commentId}")
	ResponseEntity<Void> deleteParticipationComment(@PathVariable String eventId, @PathVariable String commentId,
			@AuthenticationPrincipal AuthenticatedUser principal) {
		return delete(new EventWallUseCase.Participation(eventId, principal.getUserId()), commentId);
	}

	private EventWallUseCase.Invitation invitation(String token, AuthenticatedUser principal) {
		return new EventWallUseCase.Invitation(token, principal == null ? null : principal.getUserId());
	}

	private EventWallUseCase.Host host(String id, AuthenticatedUser principal) {
		return new EventWallUseCase.Host(id, principal.getUserId(), principal.getName());
	}

	private ResponseEntity<EventCommentPageResponse> list(EventWallUseCase.Access access, String cursor, int limit) {
		if (limit < 1 || limit > 50) { throw badRequest(); }
		var page = wall.list(access, decode(cursor), limit);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new EventCommentPageResponse(
				page.items().stream().map(EventCommentResponse::from).toList(), encode(page.nextCursor()), page.canPost()));
	}

	private ResponseEntity<EventCommentResponse> publish(EventWallUseCase.Access access, String key, EventCommentRequest request,
			String locationPrefix) {
		var result = wall.publish(access, uuid(key), request.text());
		var response = EventCommentResponse.from(result.view());
		var builder = result.created() ? ResponseEntity.created(URI.create(locationPrefix + response.id())) : ResponseEntity.ok();
		return builder.cacheControl(CacheControl.noStore()).body(response);
	}

	private ResponseEntity<Void> delete(EventWallUseCase.Access access, String commentId) {
		wall.delete(access, commentId);
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	private static String encode(Position before) {
		if (before == null) { return null; }
		String value = before.createdAt().toEpochMilli() + ":" + before.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
	}

	private static Position decode(String encoded) {
		if (encoded == null) { return null; }
		if (encoded.length() > 80) { throw badRequest(); }
		try {
			var parts = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.US_ASCII).split(":", -1);
			if (parts.length != 2) { throw badRequest(); }
			return new Position(Instant.ofEpochMilli(Long.parseLong(parts[0])), uuid(parts[1]).toString());
		} catch (IllegalArgumentException invalid) {
			throw badRequest();
		}
	}

	private static UUID uuid(String key) {
		try {
			UUID value = UUID.fromString(key);
			if (!value.toString().equalsIgnoreCase(key)) { throw badRequest(); }
			return value;
		} catch (IllegalArgumentException invalid) {
			throw badRequest();
		}
	}

	private static ResponseStatusException badRequest() { return new ResponseStatusException(HttpStatus.BAD_REQUEST); }
}

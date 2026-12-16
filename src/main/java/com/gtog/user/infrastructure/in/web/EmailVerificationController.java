package com.gtog.user.infrastructure.in.web;

import com.gtog.shared.operational.infrastructure.OperationalControl;
import static com.gtog.shared.operational.Operation.*;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.gtog.user.domain.port.in.*;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication")
public class EmailVerificationController {
	private final VerifyEmailUseCase verification;
	private final ResendVerificationUseCase resend;
	private final GetCurrentUserUseCase current;
	public EmailVerificationController(VerifyEmailUseCase verification, ResendVerificationUseCase resend, GetCurrentUserUseCase current) {
		this.verification = verification; this.resend = resend; this.current = current;
	}
	public record PreviewRequest(String token) {
		@Override public String toString() { return "VerificationPreviewRequest[redacted]"; }
	}
	public record PreviewResponse(String name, String email) {
		@Override public String toString() { return "VerificationPreviewResponse[redacted]"; }
	}

	@Operation(summary = "Consulta el nombre y correo para activar la cuenta",
			description = "Público con CSRF. Usa el token del enlace sin consumirlo.")
	@ApiResponse(responseCode = "200", description = "Nombre preliminar y correo asociado, sin consumir el token")
	@ApiResponse(responseCode = "400", description = "Token inválido, caducado o usado")
	@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido")
	@PostMapping("/verify-email/preview")
	@OperationalControl(ACCOUNT_ACTIVATION_PREVIEW)
	public ResponseEntity<PreviewResponse> preview(@RequestBody PreviewRequest request) {
		var result = verification.preview(request.token());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PreviewResponse(result.name(), result.email()));
	}

	@Operation(summary = "Verifica el correo", description = "Público con CSRF. Establece el nombre y la contraseña y activa la cuenta con el token del enlace. No inicia sesión.")
	@ApiResponses({ @ApiResponse(responseCode = "200", description = "Cuenta activada; sin cuerpo, no-store exacto"),
			@ApiResponse(responseCode = "400", description = "Token inválido, caducado o usado; detalle genérico", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido", content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "422", description = "Nombre, contraseña o zona inválidos; el token sigue disponible") })
	@OperationalControl(ACCOUNT_ACTIVATION)
	@PostMapping("/verify-email") public ResponseEntity<Void> verify(@RequestBody VerifyEmailRequest request) {
		verification.verify(request.token(), request.name(), request.newPassword(), request.timeZone()); return ResponseEntity.ok().cacheControl(CacheControl.noStore()).build();
	}
	@Operation(summary = "Reenvía la verificación", description = "Público con CSRF. Respuesta uniforme para un correo válido, también si no existe, está verificado o hay una cuota activa.")
	@ApiResponses({ @ApiResponse(responseCode = "204", description = "Solicitud recibida; sin cuerpo, no-store exacto"),
			@ApiResponse(responseCode = "403", description = "CSRF ausente o inválido", content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "422", description = "Correo inválido") })
	@OperationalControl(ACTIVATION_RESEND)
	@PostMapping("/resend-verification") public ResponseEntity<Void> resend(@RequestBody ForgotPasswordRequest request) {
		resend.resend(request.email()); return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}
	@Operation(summary = "Consulta el usuario actual", description = "Requiere sesión. Lee emailVerified de la base de datos, no de la sesión. No-store exacto.")
	@ApiResponses({ @ApiResponse(responseCode = "200", description = "Perfil y verificación vigentes"),
			@ApiResponse(responseCode = "401", description = "Sin sesión", content = @Content(schema = @Schema(implementation = ProblemDetail.class))) })
	@GetMapping("/me") public ResponseEntity<AuthUserResponse> me(@AuthenticationPrincipal AuthenticatedUser principal) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(AuthUserResponse.from(current.get(principal.getUserId())));
	}
}

package com.gtog.user.infrastructure.in.web;

import io.swagger.v3.oas.annotations.media.Schema;

public record VerifyEmailRequest(
		@Schema(description = "Token del fragmento del enlace de activación.") String token,
		@Schema(description = "Nombre definitivo de la cuenta.") String name,
		@Schema(description = "Mínimo 8 caracteres y máximo 72 bytes UTF-8.", accessMode = Schema.AccessMode.WRITE_ONLY) String newPassword,
		@Schema(description = "Zona horaria IANA del anfitrión.") String timeZone) {
	@Override public String toString() { return "VerifyEmailRequest[redacted]"; }
}

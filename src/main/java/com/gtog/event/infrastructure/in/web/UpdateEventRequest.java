package com.gtog.event.infrastructure.in.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import com.gtog.event.domain.model.Modality;
import com.gtog.event.domain.model.EventType;

@ValidFixedDateFields
public record UpdateEventRequest(

		// Sin @NotBlank: el titulo obligatorio es una regla de negocio (BlankEventTitleException, 422).
		@Schema(description = "Titulo del evento", example = "Cumpleaños de Ana")
		String title,

		@Schema(description = "Descripcion opcional del evento", example = "Trae algo para compartir")
		String description,

		@Schema(description = "Inicio en formato anterior. Alternativa a los campos startDate/startTime/endDate/endTime.", example = "2026-09-01T20:00:00")
		LocalDateTime startsAt,

		@Schema(description = "Fin opcional en formato anterior; usar junto con startsAt.", example = "2026-09-01T23:00:00")
		LocalDateTime endsAt,

		@Schema(description = "Fecha de inicio obligatoria para FIXED_DATE si no se envía startsAt.") LocalDate startDate,
		@Schema(description = "Hora local opcional. Medianoche es una hora válida.") LocalTime startTime,
		@Schema(description = "Fecha opcional, nunca anterior a startDate.") LocalDate endDate,
		@Schema(description = "Hora local opcional. Requiere endDate.") LocalTime endTime,

		@Schema(description = "Zona horaria del evento en formato IANA (region/ciudad)", example = "Europe/Madrid")
		@NotBlank String timeZone,

		@Schema(description = "Modalidad del evento: presencial o en linea", example = "IN_PERSON")
		@NotNull Modality modality,

		@Schema(description = "Ubicacion del evento. Obligatoria si modality cambia a IN_PERSON. "
				+ "Si modality no cambia y es IN_PERSON, actualiza el bloque existente.")
		@Valid VenueRequest venue,

		@Schema(description = "Acceso en linea. Obligatorio si modality cambia a ONLINE. "
				+ "Si modality no cambia y es ONLINE, actualiza el bloque existente.")
		@Valid OnlineAccessRequest onlineAccess,

		@Schema(description = "Si se permite a los invitados dejar un comentario junto a su respuesta. "
				+ "Por defecto false si se omite.", example = "false")
		Boolean allowComment,

		@Schema(description = "Si un invitado puede cambiar su respuesta una vez enviada. "
				+ "Por defecto true si se omite.", example = "true")
		Boolean allowResponseChange,

		@Schema(implementation = LocalDateTime.class, description = "Plazo local. En PUBLISHED, ausente conserva el actual; null lo quita en fecha fija si el cambio está permitido.", example = "2026-08-30T23:59:59")
		JsonNode responseDeadline,
		@Schema(description = "Tipo existente; no se puede convertir el evento. Incluir DATE_POLL al editar consultas.") EventType eventType,
		@Schema(implementation = Boolean.class, description = "Autoriza borrar todas las respuestas que existan al aplicar el cambio efectivo de planificación.")
		JsonNode confirmResponseReset) implements TemporalEventRequest {
	boolean deadlineProvided() { return responseDeadline != null; }
	boolean responseResetConfirmed() {
		if (confirmResponseReset == null || confirmResponseReset.isNull()) { return false; }
		if (!confirmResponseReset.isBoolean()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid response reset confirmation");
		}
		return confirmResponseReset.asBoolean();
	}

	LocalDateTime deadlineValue() {
		if (responseDeadline == null || responseDeadline.isNull()) { return null; }
		if (responseDeadline.isString()) {
			try {
				return LocalDateTime.parse(responseDeadline.asString());
			} catch (DateTimeParseException invalid) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid response deadline");
			}
		}
		throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid response deadline");
	}
}

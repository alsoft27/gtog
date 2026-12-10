package com.gtog.event.infrastructure.in.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonCreator;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

@Schema(description = "Selección completa para FIXED_DATE. Envía uno solo de los dos formatos de selección.")
public record RecordGuestResponseRequest(
		@ArraySchema(minItems = 1, uniqueItems = true, arraySchema = @Schema(description = "Identificadores distintos de opciones del evento"))
		List<String> responseOptionIds,
		@Schema(description = "Formato anterior de entrada para una opción", deprecated = true) String responseOptionId,
		@Schema(description = "Correo opcional para resolver la identidad de la participación") String email,
		@Schema(description = "Versión leída de la invitación. Ausente equivale a cero.") Long scheduleVersion,
		@Schema(hidden = true) boolean legacyCommentProvided) {

	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	public static RecordGuestResponseRequest from(JsonNode body) {
		if (!body.isObject() || (body.has("responseOptionIds") && body.has("responseOptionId"))) {
			throw new IllegalArgumentException("Expected one response selection format");
		}
		var ids = body.get("responseOptionIds");
		List<String> selection = null;
		if (ids != null && !ids.isNull()) {
			if (!ids.isArray()) { throw new IllegalArgumentException("Expected a list of response options"); }
			selection = new ArrayList<>();
			for (JsonNode id : ids) { selection.add(text(id)); }
		}
		var version = body.get("scheduleVersion");
		if (version != null && !version.isNull()
				&& (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 0)) {
			throw new IllegalArgumentException("Expected a non-negative schedule version");
		}
		String legacyComment = text(body.get("comment"));
		return new RecordGuestResponseRequest(selection, text(body.get("responseOptionId")), text(body.get("email")),
				version == null || version.isNull() ? null : version.asLong(),
				legacyComment != null && !legacyComment.isBlank());
	}

	List<String> selectedOptionIds() {
		return responseOptionId == null ? responseOptionIds : Collections.singletonList(responseOptionId);
	}

	private static String text(JsonNode node) {
		if (node == null || node.isNull()) { return null; }
		if (!node.isString()) { throw new IllegalArgumentException("Expected a string"); }
		return node.asString();
	}

	@Override
	public String toString() { return "RecordGuestResponseRequest[redacted]"; }
}

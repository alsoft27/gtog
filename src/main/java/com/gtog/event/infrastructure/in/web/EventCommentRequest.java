package com.gtog.event.infrastructure.in.web;

import com.fasterxml.jackson.annotation.JsonCreator;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

public record EventCommentRequest(@Schema(description = "Texto plano de 1 a 500 puntos de código") String text) {
	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	public static EventCommentRequest from(JsonNode body) {
		if (!body.isObject() || body.size() > (body.has("text") ? 1 : 0)) {
			throw new IllegalArgumentException("Expected only the comment text field");
		}
		var text = body.get("text");
		if (text == null || text.isNull()) { return new EventCommentRequest(null); }
		if (!text.isString()) { throw new IllegalArgumentException("Expected comment text as a string"); }
		return new EventCommentRequest(text.asString());
	}

	@Override public String toString() { return "EventCommentRequest[redacted]"; }
}

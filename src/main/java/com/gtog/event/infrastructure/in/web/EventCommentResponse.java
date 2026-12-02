package com.gtog.event.infrastructure.in.web;

import java.time.Instant;

import com.gtog.event.domain.model.EventComment.AuthorType;
import com.gtog.event.domain.port.in.EventWallUseCase;

public record EventCommentResponse(String id, AuthorType authorType, String authorName, String text,
		Instant createdAt, boolean canDelete) {
	static EventCommentResponse from(EventWallUseCase.View view) {
		var comment = view.comment();
		return new EventCommentResponse(comment.id(), comment.author().type(), comment.author().name(),
				comment.text(), comment.createdAt(), view.canDelete());
	}

	@Override public String toString() { return "EventCommentResponse[redacted]"; }
}

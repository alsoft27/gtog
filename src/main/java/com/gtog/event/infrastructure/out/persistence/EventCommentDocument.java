package com.gtog.event.infrastructure.out.persistence;

import java.time.Instant;
import com.gtog.event.domain.model.EventComment;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("event_comments")
public record EventCommentDocument(@Id String id, String eventId, EventComment.AuthorType authorType,
		String authorId, String authorName, String text, Instant createdAt, String requestId, long postingBucket,
		boolean visible) {
	EventComment toDomain() {
		return new EventComment(id, eventId, new EventComment.Author(authorType, authorId, authorName), text, createdAt);
	}

	@Override public String toString() { return "EventCommentDocument[redacted]"; }
}

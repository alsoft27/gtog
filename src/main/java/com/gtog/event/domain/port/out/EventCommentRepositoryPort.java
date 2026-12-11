package com.gtog.event.domain.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gtog.event.domain.model.EventComment;

public interface EventCommentRepositoryPort {
	record Position(Instant createdAt, String id) {}
	// Un resultado sin comentario corresponde a un borrado ya aplicado.
	record Stored(Optional<EventComment> comment) {}

	List<EventComment> findVisible(String eventId, Position before, int limit);
	Optional<Stored> findRequest(String eventId, EventComment.Author author, UUID requestId);
	void insert(EventComment comment, UUID requestId, long postingBucket);
	boolean hasPostingBucket(String eventId, EventComment.Author author, long bucket);
	boolean delete(String eventId, String commentId, EventComment.Author requester);
	void deleteByEventId(String eventId);
}

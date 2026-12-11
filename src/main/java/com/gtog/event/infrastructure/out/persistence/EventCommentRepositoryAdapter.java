package com.gtog.event.infrastructure.out.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.model.EventConcurrentModificationException;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

@Component
class EventCommentRepositoryAdapter implements EventCommentRepositoryPort {
	private final MongoTemplate mongo;

	EventCommentRepositoryAdapter(MongoTemplate mongo) { this.mongo = mongo; }

	@Override
	public List<EventComment> findVisible(String eventId, Position before, int limit) {
		var criteria = Criteria.where("eventId").is(eventId).and("visible").is(true);
		if (before != null) {
			criteria.orOperator(Criteria.where("createdAt").lt(before.createdAt()),
					Criteria.where("createdAt").is(before.createdAt()).and("id").lt(before.id()));
		}
		var query = Query.query(criteria).with(Sort.by(Sort.Direction.DESC, "createdAt", "id")).limit(limit);
		return mongo.find(query, EventCommentDocument.class).stream().map(EventCommentDocument::toDomain).toList();
	}

	@Override
	public Optional<Stored> findRequest(String eventId, EventComment.Author author, UUID requestId) {
		var query = Query.query(authorOf(eventId, author).and("requestId").is(requestId.toString()));
		return Optional.ofNullable(mongo.findOne(query, EventCommentDocument.class))
				.map(document -> new Stored(document.visible() ? Optional.of(document.toDomain()) : Optional.empty()));
	}

	@Override
	public void insert(EventComment comment, UUID requestId, long postingBucket) {
		var author = comment.author();
		try {
			mongo.insert(new EventCommentDocument(comment.id(), comment.eventId(), author.type(), author.id(), author.name(),
					comment.text(), comment.createdAt(), requestId.toString(), postingBucket, true));
		} catch (DuplicateKeyException duplicate) {
			// Un duplicado aborta la transacción. No continuar ni exponer la clave del driver.
			throw new EventConcurrentModificationException();
		}
	}

	@Override
	public boolean hasPostingBucket(String eventId, EventComment.Author author, long bucket) {
		return mongo.exists(Query.query(authorOf(eventId, author).and("postingBucket").is(bucket)), EventCommentDocument.class);
	}

	@Override
	public boolean delete(String eventId, String commentId, EventComment.Author requester) {
		var criteria = Criteria.where("eventId").is(eventId).and("id").is(commentId).and("visible").is(true);
		if (requester.type() == EventComment.AuthorType.GUEST) {
			criteria = criteria.and("authorType").is(requester.type()).and("authorId").is(requester.id());
		}
		return mongo.updateFirst(Query.query(criteria), new Update().set("visible", false)
				.unset("text").unset("authorName").unset("createdAt"), EventCommentDocument.class).getModifiedCount() == 1;
	}

	@Override
	public void deleteByEventId(String eventId) {
		mongo.remove(Query.query(Criteria.where("eventId").is(eventId)), EventCommentDocument.class);
	}

	private Criteria authorOf(String eventId, EventComment.Author author) {
		return Criteria.where("eventId").is(eventId).and("authorType").is(author.type()).and("authorId").is(author.id());
	}
}

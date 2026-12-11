package com.gtog.event.infrastructure.out.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import org.bson.BsonDocument;
import org.bson.Document;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.DbCallback;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.mongodb.MongoWriteException;
import com.mongodb.MongoCommandException;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.model.GuestAvailability;
import com.gtog.event.domain.model.GuestAvailabilityResponse;
import com.gtog.event.domain.model.StalePollRevisionException;
import com.gtog.event.domain.model.GuestResponseStorageException;
import com.gtog.event.domain.model.InvalidResponseOptionException;
import com.gtog.event.domain.model.ResponseChangeNotAllowedException;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseCleanupPort;

@Component
public class GuestResponseRepositoryAdapter implements GuestResponseRepositoryPort, GuestResponseCleanupPort {
	private final MongoTemplate mongo;

	public GuestResponseRepositoryAdapter(MongoTemplate mongo) { this.mongo = mongo; }

	@Override
	public GuestResponse insert(GuestResponse response) {
		try {
			Document document = new Document();
			mongo.getConverter().write(toDocument(response), document);
			// insert sigue siendo atomico. El comando conserva keyPattern; insertOne del driver
			// lo descarta al construir MongoWriteException y solo deja el mensaje con el token.
			String collection = mongo.getCollectionName(GuestResponseDocument.class);
			var command = new Document("insert", collection)
					.append("documents", List.of(document)).append("ordered", true);
			if (!TransactionSynchronizationManager.isActualTransactionActive()) {
				command.append("writeConcern", mongo.getCollection(collection).getWriteConcern().asDocument());
			}
			Document result = mongo.execute((DbCallback<Document>) database -> database.runCommand(command));
			var errors = result.getList("writeErrors", Document.class, List.of());
			if (!errors.isEmpty()) {
				Document error = errors.getFirst();
				if (Integer.valueOf(11000).equals(error.getInteger("code"))
						&& isResponseKeyPattern(error.toBsonDocument())) {
					throw new ResponseChangeNotAllowedException();
				}
				throw new GuestResponseStorageException();
			}
			if (result.containsKey("writeConcernError") || result.getInteger("n", 0) != 1) {
				throw new GuestResponseStorageException();
			}
			return response;
		} catch (DuplicateKeyException duplicate) {
			if (isResponseKeyDuplicate(duplicate)) { throw new ResponseChangeNotAllowedException(); }
			throw new GuestResponseStorageException();
		} catch (DataAccessException failure) {
			if (MongoEventConsistencyAdapter.isTransient(failure)) { throw failure; }
			throw new GuestResponseStorageException();
		}
	}

	@Override
	public GuestResponse upsert(GuestResponse response) {
		try {
			return update(response, true);
		} catch (DuplicateKeyException duplicate) {
			if (!isResponseKeyDuplicate(duplicate)) { throw new GuestResponseStorageException(); }
			if (TransactionSynchronizationManager.isActualTransactionActive()) { throw duplicate; }
			// Una insercion concurrente gano: reintentar solo la actualizacion atomica, sin consultar existencia.
			try { return update(response, false); }
			catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
		} catch (DataAccessException failure) {
			if (MongoEventConsistencyAdapter.isTransient(failure)) { throw failure; }
			throw new GuestResponseStorageException();
		}
	}

	private GuestResponse update(GuestResponse response, boolean upsert) {
		Update update = new Update().setOnInsert("eventId", response.eventId()).setOnInsert("guestToken", response.guestToken())
				.setOnInsert("answeredAt", response.answeredAt()).set("responseOptionIds", response.responseOptionIds())
				.unset("responseOptionId")
				.set("updatedAt", response.updatedAt());
		var document = mongo.findAndModify(key(response.eventId(), response.guestToken()), update,
				FindAndModifyOptions.options().upsert(upsert).returnNew(true), Document.class, collection());
		if (document == null) { throw new GuestResponseStorageException(); }
		return toDomain(document);
	}

	@Override
	public Optional<GuestResponse> find(String eventId, String guestToken) {
		try {
			return Optional.ofNullable(mongo.findOne(fixedDateResponses(key(eventId, guestToken)), Document.class, collection()))
					.map(this::toDomain);
		}
		catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
	}

	private Query key(String eventId, String token) {
		return Query.query(Criteria.where("eventId").is(eventId).and("guestToken").is(token));
	}

	@Override
	public List<GuestResponse> findByEventIds(Set<String> eventIds) {
		if (eventIds.isEmpty()) { return List.of(); }
		try {
			return mongo.find(fixedDateResponses(Query.query(Criteria.where("eventId").in(eventIds))), Document.class, collection())
					.stream().map(this::toDomain).toList();
		} catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
	}

	@Override
	public Map<Key, OwnAnswer> findOwnAnswers(Set<Key> keys) {
		if (keys.isEmpty()) { return Map.of(); }
		try {
			var filters = keys.stream().map(key -> Criteria.where("eventId").is(key.eventId())
					.and("guestToken").is(key.guestToken())).toList();
			var query = Query.query(new Criteria().orOperator(filters));
			query.fields().include("eventId", "guestToken", "availability", "responseOptionIds",
					"responseOptionId", "answeredAt", "updatedAt").exclude("_id");
			var answers = new HashMap<Key, OwnAnswer>();
			for (Document document : mongo.find(query, Document.class, collection())) {
				var key = new Key(document.getString("eventId"), document.getString("guestToken"));
				var answer = document.containsKey("availability")
						? new OwnAnswer(null, mongo.getConverter().read(AvailabilityResponseDocument.class, document).availability())
						: new OwnAnswer(toDomain(document), null);
				answers.put(key, answer);
			}
			return answers;
		} catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
	}

	@Override
	public Set<String> findAnsweredOptionIds(String eventId) {
		try {
			Query query = fixedDateResponses(Query.query(Criteria.where("eventId").is(eventId)));
			query.fields().include("responseOptionIds", "responseOptionId").exclude("_id");
			Set<String> selected = new HashSet<>();
			for (Document document : mongo.find(query, Document.class, collection())) {
				selected.addAll(GuestResponse.requireValidSelection(readOptionIds(document)));
			}
			return Set.copyOf(selected);
		} catch (DataAccessException | InvalidResponseOptionException failure) {
			throw new GuestResponseStorageException();
		}
	}

	@Override
	public boolean hasResponse(String eventId, String guestToken) {
		try { return mongo.exists(key(eventId, guestToken), GuestResponseDocument.class); }
		catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
	}

	@Override
	public void deleteResponse(String eventId, String guestToken) {
		try { mongo.remove(key(eventId, guestToken), GuestResponseDocument.class); }
		catch (DataAccessException failure) { throw new GuestResponseStorageException(); }
	}

	@Override
	public GuestAvailability saveAvailability(String eventId, String guestToken, GuestAvailability availability, boolean allowChange) {
		try {
			return updateAvailability(eventId, guestToken, availability, allowChange, true);
		} catch (DuplicateKeyException duplicate) {
			try {
				var stored = updateAvailability(eventId, guestToken, availability, allowChange, false);
				if (stored != null) { return stored; }
				var current = mongo.findOne(key(eventId, guestToken), AvailabilityResponseDocument.class);
				if (current == null) { throw new GuestResponseStorageException(); }
				if (current.availability() != null && current.availability().pollRevision() > availability.pollRevision()) {
					throw new StalePollRevisionException();
				}
				if (!allowChange && current.availability() != null
						&& current.availability().pollRevision() == availability.pollRevision()) {
					throw new ResponseChangeNotAllowedException();
				}
				throw new GuestResponseStorageException();
			} catch (DataAccessException failure) {
				if (MongoEventConsistencyAdapter.isTransient(failure)) { throw failure; }
				throw new GuestResponseStorageException();
			}
		} catch (DataAccessException failure) {
			if (MongoEventConsistencyAdapter.isTransient(failure)) { throw failure; }
			throw new GuestResponseStorageException();
		}
	}

	private GuestAvailability updateAvailability(String eventId, String token, GuestAvailability availability,
			boolean allowChange, boolean upsert) {
		long revision = availability.pollRevision();
		var previousRevision = Criteria.where("availability.pollRevision");
		var comparison = allowChange ? previousRevision.lte(revision) : previousRevision.lt(revision);
		Query query = key(eventId, token).addCriteria(new Criteria().orOperator(
				Criteria.where("availability").exists(false), comparison));
		var now = java.util.Date.from(availability.updatedAt());
		var sameRound = new Document("$eq", List.of("$availability.pollRevision", revision));
		var block = new Document("pollRevision", revision)
				.append("candidateDateIds", new Document("$literal", availability.candidateDateIds()))
				.append("answeredAt", new Document("$cond", List.of(sameRound, "$availability.answeredAt", now)))
				.append("updatedAt", now);
		var update = AggregationUpdate.from(List.of(context -> new Document("$set", new Document("availability", block)),
				context -> new Document("$unset", List.of("responseOptionId", "responseOptionIds", "answeredAt", "updatedAt"))));
		var result = mongo.findAndModify(query, update, FindAndModifyOptions.options().upsert(upsert).returnNew(true),
				AvailabilityResponseDocument.class);
		return result == null ? null : result.availability();
	}

	@Override
	public Optional<GuestAvailability> findAvailability(String eventId, String guestToken, long revision) {
		try {
			Query query = key(eventId, guestToken).addCriteria(Criteria.where("availability.pollRevision").is(revision));
			return Optional.ofNullable(mongo.findOne(query, AvailabilityResponseDocument.class))
					.map(AvailabilityResponseDocument::availability);
		} catch (DataAccessException failure) {
			throw new GuestResponseStorageException();
		}
	}

	@Override
	public List<GuestAvailabilityResponse> findAvailabilityByEventIds(Set<String> eventIds) {
		if (eventIds.isEmpty()) { return List.of(); }
		try {
			var query = Query.query(Criteria.where("eventId").in(eventIds).and("availability").ne(null));
			return mongo.find(query, AvailabilityResponseDocument.class).stream()
					.map(document -> new GuestAvailabilityResponse(document.eventId(), document.guestToken(), document.availability()))
					.toList();
		} catch (DataAccessException failure) {
			throw new GuestResponseStorageException();
		}
	}

	@Override
	public Set<String> findAvailabilityTokens(String eventId, long revision) {
		try {
			var query = Query.query(Criteria.where("eventId").is(eventId).and("availability.pollRevision").is(revision));
			return Set.copyOf(mongo.findDistinct(query, "guestToken", AvailabilityResponseDocument.class, String.class));
		} catch (DataAccessException failure) {
			throw new GuestResponseStorageException();
		}
	}

	@Override
	public boolean hasAvailability(String eventId, String guestToken, long revision) {
		return findAvailability(eventId, guestToken, revision).isPresent();
	}

	// D-DUP-KEY: codigo y keyPattern estructurados; nunca buscar palabras en el mensaje E11000.
	private boolean isResponseKeyDuplicate(DuplicateKeyException duplicate) {
		for (Throwable cause = duplicate.getCause(); cause != null; cause = cause.getCause()) {
			BsonDocument details = null;
			if (cause instanceof MongoWriteException write && write.getError().getCode() == 11000) {
				details = write.getError().getDetails();
			} else if (cause instanceof MongoCommandException command && command.getErrorCode() == 11000) {
				details = command.getResponse();
			}
			if (details != null && isResponseKeyPattern(details)) { return true; }
		}
		return false;
	}

	private boolean isResponseKeyPattern(BsonDocument details) {
		if (!details.isDocument("keyPattern")) { return false; }
		var pattern = details.getDocument("keyPattern");
		return pattern.size() == 2 && pattern.containsKey("eventId") && pattern.containsKey("guestToken");
	}

	private GuestResponseDocument toDocument(GuestResponse r) {
		return new GuestResponseDocument(r.eventId(), r.guestToken(), r.responseOptionIds(), r.answeredAt(), r.updatedAt());
	}

	private GuestResponse toDomain(Document document) {
		try {
			return new GuestResponse(document.getString("eventId"), document.getString("guestToken"),
					readOptionIds(document),
					instant(document.getDate("answeredAt")), instant(document.getDate("updatedAt")));
		} catch (ClassCastException | InvalidResponseOptionException invalid) {
			throw new GuestResponseStorageException();
		}
	}

	private List<String> readOptionIds(Document document) {
		// La presencia del plural manda también cuando su valor es nulo o inválido.
		Object value = document.containsKey("responseOptionIds") ? document.get("responseOptionIds")
				: Collections.singletonList(document.get("responseOptionId"));
		if (!(value instanceof List<?> values)) { throw new GuestResponseStorageException(); }
		List<String> ids = new ArrayList<>();
		for (Object entry : values) {
			if (!(entry instanceof String id)) { throw new GuestResponseStorageException(); }
			ids.add(id);
		}
		return ids;
	}

	private Query fixedDateResponses(Query query) {
		return query.addCriteria(Criteria.where("availability").exists(false));
	}

	@Override
	public long countFixedDateResponses(String eventId) {
		return mongo.count(fixedDateResponses(Query.query(Criteria.where("eventId").is(eventId))), GuestResponseDocument.class);
	}

	@Override
	public void deleteFixedDateResponses(String eventId) {
		mongo.remove(fixedDateResponses(Query.query(Criteria.where("eventId").is(eventId))), GuestResponseDocument.class);
	}

	private String collection() { return mongo.getCollectionName(GuestResponseDocument.class); }

	private Instant instant(Date value) { return value == null ? null : value.toInstant(); }
	@Override
	public void deleteByEventId(String eventId) {
		mongo.remove(Query.query(Criteria.where("eventId").is(eventId)), GuestResponseDocument.class);
	}

}

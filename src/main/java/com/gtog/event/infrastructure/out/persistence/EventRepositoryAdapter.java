package com.gtog.event.infrastructure.out.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.data.domain.Sort;
import com.gtog.event.domain.model.EventStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import com.gtog.event.domain.model.EventStorageException;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@Component
public class EventRepositoryAdapter implements EventRepositoryPort {

	private final EventMongoRepository eventMongoRepository;
	private final EventMapper eventMapper;
	private final MongoTemplate mongo;

	public EventRepositoryAdapter(EventMongoRepository eventMongoRepository, EventMapper eventMapper, MongoTemplate mongo) {
		this.eventMongoRepository = eventMongoRepository;
		this.eventMapper = eventMapper;
		this.mongo = mongo;
	}

	@Override
	public boolean fenceDependentWrite(Event event) {
		// El borrado, los votos y las publicaciones del muro escriben el mismo documento.
		var query = Query.query(Criteria.where("_id").is(event.getId()).and("version").is(event.getVersion()));
		// El tipo BSON evita que Spring incremente automáticamente la versión del agregado.
		return mongo.updateFirst(query, new Update().inc("responseWriteFence", 1L), Document.class,
				mongo.getCollectionName(EventDocument.class)).getModifiedCount() == 1;
	}

	@Override
	public Event insert(Event event) {
		try {
			return eventMapper.toDomain(eventMongoRepository.insert(eventMapper.toDocument(event)));
		} catch (DuplicateKeyException exception) {
			throw new EventStorageException();
		}
	}

	@Override
	public Event updateExisting(Event event) {
		try {
			if (event.getVersion() != null) {
				return eventMapper.toDomain(eventMongoRepository.save(eventMapper.toDocument(event)));
			}
			// Una versión ausente se considera inserción en save(). Un documento legado solo se reemplaza si sigue presente.
			var query = Query.query(Criteria.where("id").is(event.getId()).and("version").isNull());
			var replacement = eventMapper.toDocument(event, 0L);
			if (mongo.replace(query, replacement).getMatchedCount() != 1) {
				throw new OptimisticLockingFailureException("Event changed concurrently");
			}
			return eventMapper.toDomain(replacement);
		} catch (DuplicateKeyException exception) {
			throw new EventStorageException();
		}
	}

	@Override
	public boolean deleteOwned(String eventId, String hostId) {
		var query = Query.query(Criteria.where("id").is(eventId).and("hostId").is(hostId));
		return mongo.remove(query, EventDocument.class).getDeletedCount() == 1;
	}

	@Override
	public Optional<Event> findById(String id) {
		return eventMongoRepository.findById(id).map(eventMapper::toDomain);
	}

	@Override
	public Optional<Event> findByGuestToken(String token) {
		return eventMongoRepository.findByGuestsToken(token).map(eventMapper::toDomain);
	}

	@Override
	public List<Event> findByHostId(String hostId) {
		return eventMongoRepository.findByHostId(hostId).stream().map(eventMapper::toDomain).toList();
	}
	@Override
	public Optional<Event> findParticipation(String eventId, String userId) {
		var query = participations(userId).addCriteria(Criteria.where("id").is(eventId));
		return Optional.ofNullable(mongo.findOne(query, EventDocument.class)).map(eventMapper::toDomain);
	}

	@Override
	public List<Event> findParticipations(String userId) {
		var query = participations(userId).with(Sort.by("id"));
		return mongo.find(query, EventDocument.class).stream().map(eventMapper::toDomain).toList();
	}

	private Query participations(String userId) {
		return Query.query(Criteria.where("guests.userId").is(userId)
				.and("status").in(EventStatus.PUBLISHED, EventStatus.FINISHED, EventStatus.CANCELLED));
	}

}

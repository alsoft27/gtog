package com.gtog.event.infrastructure.out.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.data.domain.Sort;
import com.gtog.event.domain.model.EventStatus;
import org.springframework.dao.DuplicateKeyException;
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
	public boolean fenceGuestResponse(Event event) {
		// El cambio de horario y el voto escriben el mismo documento dentro de su sesión.
		// Este campo interno fuerza el conflicto de escritura sin aumentar la versión del agregado.
		var query = Query.query(Criteria.where("_id").is(event.getId()).and("version").is(event.getVersion()));
		return mongo.updateFirst(query, new Update().inc("responseWriteFence", 1L), Document.class,
				mongo.getCollectionName(EventDocument.class)).getModifiedCount() == 1;
	}

	@Override
	public Event save(Event event) {
		try {
			EventDocument saved = eventMongoRepository.save(eventMapper.toDocument(event));
			return eventMapper.toDomain(saved);
		} catch (DuplicateKeyException exception) {
			throw new EventStorageException();
		}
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

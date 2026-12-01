package com.gtog.event.infrastructure.out.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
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
}

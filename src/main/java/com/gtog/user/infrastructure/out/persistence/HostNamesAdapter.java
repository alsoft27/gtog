package com.gtog.user.infrastructure.out.persistence;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.gtog.event.domain.port.out.HostNamesPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

@Component
class HostNamesAdapter implements HostNamesPort {
	private final MongoTemplate mongo;

	HostNamesAdapter(MongoTemplate mongo) { this.mongo = mongo; }

	@Override
	public Map<String, String> findNames(Set<String> hostIds) {
		if (hostIds.isEmpty()) { return Map.of(); }
		var query = Query.query(Criteria.where("id").in(hostIds));
		query.fields().include("id", "name");
		var names = new HashMap<String, String>();
		for (UserDocument user : mongo.find(query, UserDocument.class)) {
			names.put(user.getId(), user.getName());
		}
		return names;
	}
}

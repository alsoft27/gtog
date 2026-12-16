package com.gtog.shared.operational.infrastructure;

import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalConfigurationReader;
import com.gtog.shared.operational.OperationalPolicy;

@Component
class MongoOperationalConfigurationReader implements OperationalConfigurationReader {
	static final String COLLECTION = "operational_controls";
	private static final List<String> IDS = Arrays.stream(Operation.values()).map(Operation::name).toList();
	private final MongoTemplate mongo;

	MongoOperationalConfigurationReader(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public ReadResult read() {
		var query = Query.query(Criteria.where("_id").in(IDS)).limit(IDS.size()).maxTime(Duration.ofSeconds(3));
		query.fields().include("enabled", "monitoringEnabled", "notificationsEnabled", "windowSeconds",
				"warningThreshold", "criticalThreshold", "maxAccepted", "protection");
		var valid = new EnumMap<Operation, OperationalPolicy>(Operation.class);
		var invalid = EnumSet.noneOf(Operation.class);
		for (var document : mongo.find(query, Document.class, COLLECTION)) {
			var operation = Operation.valueOf(document.getString("_id"));
			try {
				valid.put(operation, settings(document).toPolicy(operation));
			} catch (ClassCastException | IllegalArgumentException failure) {
				invalid.add(operation);
			}
		}
		return new ReadResult(valid, invalid);
	}

	private static OperationalPolicySettings settings(Document document) {
		var protection = document.get("protection", Document.class);
		return new OperationalPolicySettings(document.getBoolean("enabled"), document.getBoolean("monitoringEnabled"),
				document.getBoolean("notificationsEnabled"), number(document, "windowSeconds"),
				number(document, "warningThreshold"), number(document, "criticalThreshold"), number(document, "maxAccepted"),
				protection == null ? null : new OperationalPolicySettings.ProtectionSettings(protection.getBoolean("enabled"),
						number(protection, "maxAccepted"), number(protection, "cooldownSeconds")));
	}

	private static Integer number(Document document, String field) {
		var value = document.get(field);
		if (value == null || value instanceof Integer) { return (Integer) value; }
		if (value instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
			return number.intValue();
		}
		throw new IllegalArgumentException("Expected an operational integer");
	}
}

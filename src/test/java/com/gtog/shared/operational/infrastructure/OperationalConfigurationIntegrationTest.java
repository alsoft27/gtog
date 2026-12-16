package com.gtog.shared.operational.infrastructure;

import static com.gtog.shared.operational.Operation.LOGIN;
import static com.gtog.shared.operational.Operation.OUTBOUND_EMAIL;
import static com.gtog.shared.operational.OperationalControlEngine.State.DISABLED;
import static com.gtog.shared.operational.OperationalControlEngine.State.UNCONFIGURED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;

import com.gtog.shared.operational.OperationalControlEngine;

@SpringBootTest
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class OperationalConfigurationIntegrationTest {
	private static final String COLLECTION = MongoOperationalConfigurationReader.COLLECTION;
	private final MongoTemplate mongo;
	private final MongoOperationalConfigurationReader reader;

	OperationalConfigurationIntegrationTest(MongoTemplate mongo, MongoOperationalConfigurationReader reader) {
		this.mongo = mongo;
		this.reader = reader;
	}

	@BeforeEach
	@AfterEach
	void clearFixtures() {
		assertThat(mongo.getDb().getName()).isEqualTo("gtog_test");
		mongo.remove(Query.query(Criteria.where("_id").in(List.of(LOGIN.name(), OUTBOUND_EMAIL.name()))), COLLECTION);
	}

	@Test
	void publishesValidEntriesIndependentlyAndRetainsLastValidDocumentAfterDeletion() {
		var engine = new OperationalControlEngine(true, () -> 0L, Map.of());
		var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
		var refresh = new OperationalConfigurationRefresh(reader, engine, new OperationalMetrics(meters, engine),
				new OperationalAlerts(null, meters, System::nanoTime));
		refresh.refresh();
		assertThat(engine.inspect(LOGIN).state()).isEqualTo(UNCONFIGURED);
		mongo.insert(new Document("_id", OUTBOUND_EMAIL.name()).append("enabled", false)
				.append("description", "Fixture informativo"), COLLECTION);
		mongo.insert(login().append("criticalThreshold", "invalid"), COLLECTION);
		assertThat(reader.read().invalid()).containsExactly(LOGIN);
		refresh.refresh();
		assertThat(engine.inspect(OUTBOUND_EMAIL).state()).isEqualTo(DISABLED);
		assertThat(engine.inspect(LOGIN).state()).isEqualTo(UNCONFIGURED);

		mongo.save(login(), COLLECTION);
		refresh.refresh();
		assertThat(engine.admit(LOGIN, 3).admitted()).isTrue();
		mongo.save(login().append("maxAccepted", 2L), COLLECTION);
		refresh.refresh();
		assertThat(engine.admit(LOGIN).status().admitted()).isEqualTo(3);
		assertThat(engine.admit(LOGIN).admitted()).isFalse();
		clearFixtures();
		refresh.refresh();
		assertThat(engine.inspect(OUTBOUND_EMAIL).state()).isEqualTo(DISABLED);
		assertThat(engine.inspect(LOGIN).admitted()).isEqualTo(3);
	}

	private static Document login() {
		return new Document("_id", LOGIN.name()).append("enabled", true).append("monitoringEnabled", true)
				.append("notificationsEnabled", true).append("windowSeconds", 60)
				.append("warningThreshold", 1).append("criticalThreshold", 2).append("maxAccepted", 3);
	}
}

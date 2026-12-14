package com.gtog;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class GtogApplicationTests {

	private final MongoDatabaseFactory databaseFactory;

	GtogApplicationTests(MongoDatabaseFactory databaseFactory) {
		this.databaseFactory = databaseFactory;
	}

	@Test
	void connectsOnlyToTheTestDatabase() {
		var database = databaseFactory.getMongoDatabase();
		assertThat(database.getName()).isEqualTo("gtog_test");
		String ciReplicaSet = System.getenv("GTOG_CI_MONGO_SET");
		if (ciReplicaSet != null) {
			var hello = database.runCommand(new Document("hello", 1));
			assertThat(hello.getString("setName")).isEqualTo(ciReplicaSet);
			assertThat(hello.getBoolean("isWritablePrimary")).isTrue();
		}
	}

}

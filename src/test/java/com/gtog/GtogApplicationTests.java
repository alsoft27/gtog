package com.gtog;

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
		assertThat(databaseFactory.getMongoDatabase().getName()).isEqualTo("gtog_test");
	}

}

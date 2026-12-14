package com.gtog.shared.config;

import com.gtog.event.domain.port.out.EmailSenderPort;
import com.gtog.event.infrastructure.in.web.PublicJoinCookie;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
		"spring.config.additional-location=file:${user.dir}/src/test/resources/deployment/application-prod.properties",
		"MONGODB_URI=mongodb://127.0.0.1/?authSource=admin",
		"PUBLIC_BASE_URL=https://gtog.example.invalid",
		"APP_CORS_ALLOWED_ORIGIN=https://gtog.example.invalid",
		"MAIL_FROM=contact@example.invalid",
		"MAILJET_API_KEY=fixture-key",
		"MAILJET_SECRET_KEY=fixture-secret"
})
@ActiveProfiles("prod")
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ProductionProfileTest {
	@MockitoBean private MongoClient mongoClient;
	@MockitoBean private MongoIndexInitializer indexes;
	@MockitoBean private EmailSenderPort mail;
	private final MongoDatabaseFactory factory;
	private final Environment environment;
	private final MockMvc mvc;
	private final PublicJoinCookie joinCookie;

	ProductionProfileTest(MongoDatabaseFactory factory, Environment environment, MockMvc mvc, PublicJoinCookie joinCookie) {
		this.factory = factory;
		this.environment = environment;
		this.mvc = mvc;
		this.joinCookie = joinCookie;
	}

	@Test
	void configuresTheRealDatabaseFactoryWithTheProductionDatabase() {
		var database = mock(MongoDatabase.class);
		when(mongoClient.getDatabase("gtog_prod")).thenReturn(database);
		assertThat(factory.getMongoDatabase()).isSameAs(database);
		verify(mongoClient).getDatabase("gtog_prod");
	}

	@Test
	void securesSessionCsrfAndPublicJoinCookiesWithTheExistingPaths() throws Exception {
		assertThat(environment.getProperty("server.servlet.session.cookie.secure", Boolean.class)).isTrue();
		assertThat(environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
		assertThat(environment.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
		assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("none");
		mvc.perform(get("/api/auth/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().secure("XSRF-TOKEN", true))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false))
				.andExpect(cookie().path("XSRF-TOKEN", "/"))
				.andExpect(result -> assertThat(result.getResponse().getCookie("XSRF-TOKEN").getAttribute("SameSite"))
						.isEqualTo("Lax"));
		var cookie = joinCookie.create("join-fixture", "guest-fixture");
		assertThat(cookie.getName()).startsWith("gtog_join_");
		assertThat(cookie.isSecure()).isTrue();
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.getSameSite()).isEqualTo("Lax");
		assertThat(cookie.getPath()).isEqualTo("/api/invitations/join");
	}

	@Test
	void retainsSanitizedHealthAndKeepsGeneratedDocumentationDisabled() throws Exception {
		var database = mock(MongoDatabase.class);
		when(mongoClient.getDatabase("gtog_prod")).thenReturn(database);
		when(database.getName()).thenReturn("gtog_prod");
		when(database.runCommand(new Document("ping", 1), Document.class)).thenReturn(new Document("ok", 1));
		mvc.perform(get("/actuator/health")).andExpect(status().isOk())
				.andExpect(content().json("{\"status\":\"UP\"}"))
				.andExpect(content().string(not(containsString("gtog_prod"))));
		when(database.runCommand(new Document("ping", 1), Document.class)).thenThrow(new IllegalStateException("simulated"));
		mvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable())
				.andExpect(content().json("{\"status\":\"DOWN\"}"));
		assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
		assertThat(environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
		mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
	}
}

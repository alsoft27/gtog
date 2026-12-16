package com.gtog.shared.operational.infrastructure;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalPolicy;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.operational.refresh-interval=29s")
@ActiveProfiles({"test", "local"})
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class OperationalWiringIntegrationTest {
	private final MockMvc mvc;
	private final OperationalControlEngine engine;
	private final MongoTemplate mongo;
	private final MeterRegistry meters;
	private final RequestMappingHandlerMapping routes;
	private final ApplicationContext context;
	private final JsonMapper json;

	OperationalWiringIntegrationTest(MockMvc mvc, OperationalControlEngine engine, MongoTemplate mongo,
			MeterRegistry meters, @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes,
			ApplicationContext context, JsonMapper json) {
		this.mvc = mvc;
		this.engine = engine;
		this.mongo = mongo;
		this.meters = meters;
		this.routes = routes;
		this.context = context;
		this.json = json;
	}

	@AfterEach
	void restore() {
		engine.update(Map.of(Operation.USER_REGISTRATION, Operation.USER_REGISTRATION.defaultPolicy(),
				Operation.PARTICIPATION_RESPONSE, Operation.PARTICIPATION_RESPONSE.defaultPolicy()));
	}

	@Test
	void protectsAllDeclaredRoutesAndDocumentsNewResponsesInBothContracts() throws Exception {
		var versioned = json.readTree(Files.readString(Path.of("docs/openapi.json")));
		var generated = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString());
		var operations = EnumSet.noneOf(Operation.class);
		int protectedRoutes = 0;
		for (var entry : routes.getHandlerMethods().entrySet()) {
			var handler = entry.getValue();
			var control = handler.getMethodAnnotation(OperationalControl.class);
			if (control == null) { continue; }
			operations.add(control.value());
			assertThat(AopUtils.isCglibProxy(context.getBean(handler.getBean().toString()))).isTrue();
			for (var path : entry.getKey().getPatternValues()) {
				for (var verb : entry.getKey().getMethodsCondition().getMethods()) {
					var pointer = "/paths/" + path.replace("/", "~1") + "/" + verb.name().toLowerCase(java.util.Locale.ROOT);
					for (var code : Set.of("429", "503")) {
						var expected = versioned.at(pointer + "/responses/" + code);
						assertThat(expected.path("$ref").asString()).startsWith("#/components/responses/Operational");
						assertThat(generated.at(pointer + "/responses/" + code)).isEqualTo(expected);
						var ref = expected.path("$ref").asString().substring(1);
						assertThat(generated.at(ref).path("description")).isEqualTo(versioned.at(ref).path("description"));
						assertThat(generated.at(ref).at("/headers/Cache-Control/schema/const").asString()).isEqualTo("no-store");
						if (code.equals("429")) {
							assertThat(generated.at(ref).at("/headers/Retry-After/schema/minimum").asInt()).isEqualTo(1);
						}
					}
					protectedRoutes++;
				}
			}
		}
		assertThat(protectedRoutes).isEqualTo(19);
		var reason = "/components/schemas/SendInvitationsResult/properties/reason/enum";
		assertThat(versioned.at(reason).toString()).contains("OPERATION_DISABLED");
		assertThat(generated.at(reason)).isEqualTo(versioned.at(reason));
		assertThat(operations).containsExactlyInAnyOrderElementsOf(EnumSet.complementOf(EnumSet.of(
				Operation.AUTOMATIC_INVITATIONS, Operation.VERIFICATION_EMAIL, Operation.PASSWORD_RECOVERY_EMAIL,
				Operation.POLL_NOTICES, Operation.OUTBOUND_EMAIL)));
	}

	@Test
	void securityAndCsrfRunBeforeOperationalAdmissionAndRejectedWritesHaveNoEffects() throws Exception {
		var baseline = meter("received", "USER_REGISTRATION");
		long users = mongo.getCollection("users").countDocuments();
		engine.update(Map.of(Operation.USER_REGISTRATION, new OperationalPolicy(false, true, true,
				Operation.USER_REGISTRATION.defaultPolicy().window(), null)));
		var input = "{\"name\":\"Synthetic\",\"email\":\"operational@example.invalid\"}";
		mvc.perform(post("/api/auth/register").contentType("application/json").content(input)).andExpect(status().isForbidden());
		assertThat(meter("received", "USER_REGISTRATION")).isEqualTo(baseline);
		mvc.perform(post("/api/auth/register").with(csrf().asHeader()).contentType("application/json").content(input))
				.andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.code").value("OPERATION_DISABLED"));
		assertThat(meter("received", "USER_REGISTRATION")).isEqualTo(baseline + 1);
		assertThat(mongo.getCollection("users").countDocuments()).isEqualTo(users);
	}

	@Test
	void bothInvitationResponseRoutesShareOneBudgetAndSanitizeRejection() throws Exception {
		var policy = new OperationalPolicy(true, true, true, new OperationalPolicy.Window(900, 1, 2, 2), null);
		engine.update(Map.of(Operation.PARTICIPATION_RESPONSE, policy));
		var baseline = meter("admitted", "PARTICIPATION_RESPONSE");
		mvc.perform(put("/api/invitations/fixture-private-token/response").contentType("application/json").content("{}"))
				.andExpect(status().isNotFound());
		mvc.perform(put("/api/invitations/fixture-private-token/availability").contentType("application/json").content("{}"))
				.andExpect(status().isNotFound());
		mvc.perform(put("/api/invitations/fixture-private-token/response").contentType("application/json").content("{}"))
				.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
				.andExpect(jsonPath("$.code").value("OPERATION_RATE_LIMITED"))
				.andExpect(jsonPath("$.instance").value("/api/invitations"))
				.andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("fixture-private-token"))));
		assertThat(meter("admitted", "PARTICIPATION_RESPONSE")).isEqualTo(baseline + 2);
	}

	@Test
	void loginPausesOnlyTheFailingIdentifierAndDoesNotTagIt() throws Exception {
		var bad = "{\"email\":\"operational-login@example.invalid\",\"password\":\"not-a-real-password\"}";
		for (int attempt = 0; attempt < 5; attempt++) {
			mvc.perform(post("/api/auth/login").with(csrf().asHeader()).contentType("application/json").content(bad))
					.andExpect(status().isUnauthorized());
		}
		mvc.perform(post("/api/auth/login").with(csrf().asHeader()).contentType("application/json").content(bad))
				.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
				.andExpect(jsonPath("$.code").value("OPERATION_RATE_LIMITED"));
		mvc.perform(post("/api/auth/login").with(csrf().asHeader()).contentType("application/json")
				.content(bad.replace("operational-login", "independent-login"))).andExpect(status().isUnauthorized());
		assertThat(meters.find("gtog.operational.rejected").tags("operation", "LOGIN", "boundary", "HTTP",
				"reason", "LOGIN_GUARD").counter().count()).isEqualTo(1);
		assertThat(meters.getMeters()).filteredOn(meter -> meter.getId().getName().startsWith("gtog.operational."))
				.allSatisfy(meter -> assertThat(meter.getId().getTags()).allSatisfy(tag -> {
					assertThat(tag.getKey()).isIn("operation", "boundary", "outcome", "reason", "transition");
					assertThat(tag.getValue()).doesNotContain("@", "operational-login", "independent-login");
				}));
	}

	@Test
	void aGuestBatchUsesOneHttpAdmissionAndTheWeightOfAllRequestedGuests() throws Exception {
		var before = engine.inspect(Operation.GUEST_BATCH_ADDITION).admitted();
		var counter = meter("admitted", "GUEST_BATCH_ADDITION");
		var principal = new com.gtog.user.infrastructure.out.security.AuthenticatedUser(
				"operational-host", "Fixture", "operational-host@example.invalid", "unused", "UTC", true);
		var body = """
				{"guests":[{"name":"A","email":"a@example.invalid"},{"name":"B","email":"b@example.invalid"}]}
				""";
		mvc.perform(post("/api/events/nonexistent-operational-event/guests/batch")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(principal))
				.with(csrf().asHeader()).contentType("application/json").content(body)).andExpect(status().isNotFound());
		assertThat(engine.inspect(Operation.GUEST_BATCH_ADDITION).admitted()).isEqualTo(before + 2);
		assertThat(meter("admitted", "GUEST_BATCH_ADDITION")).isEqualTo(counter + 1);
	}

	private double meter(String name, String operation) {
		var counter = meters.find("gtog.operational." + name).tags("operation", operation, "boundary", "HTTP").counter();
		return counter == null ? 0 : counter.count();
	}
}

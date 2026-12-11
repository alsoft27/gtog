package com.gtog.event.infrastructure.in.web;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import com.gtog.UserTestFixtures;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventGuestRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseCleanupPort;
import com.gtog.event.domain.port.out.PublicInvitationRepositoryPort;
import com.gtog.event.infrastructure.out.mail.CapturingEmailSenderAdapter;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.gtog.event.GuestTestFixtures.guest;
import static com.gtog.event.InvitationTestFixtures.NOW;
import static com.gtog.event.InvitationTestFixtures.event;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles({"test", "local"})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class DeleteEventIntegrationTest {
	private static final String EVENT = "event-id";
	private static final String OTHER = "other-event";
	private static final String HOST = "host-1";
	private static final String GUEST = "guest-account";
	private static final String JOIN = "J".repeat(43);
	private static final String PATH = "/api/events/" + EVENT;
	private static final String PARTICIPATION = "/api/participations/" + EVENT;
	private final MockMvc mvc;
	private final MongoTemplate mongo;
	@MockitoSpyBean private CapturingEmailSenderAdapter mail;
	private final EventGuestRepositoryPort guests;
	private final GuestResponseRepositoryPort responses;
	@MockitoBean private Clock clock;
	@MockitoSpyBean private EventRepositoryPort events;
	@MockitoSpyBean private EventCommentRepositoryPort comments;
	@MockitoSpyBean private PublicInvitationRepositoryPort publicLinks;
	@MockitoSpyBean private GuestResponseCleanupPort responseCleanup;

	DeleteEventIntegrationTest(MockMvc mvc, MongoTemplate mongo,
			EventGuestRepositoryPort guests, GuestResponseRepositoryPort responses) {
		this.mvc = mvc;
		this.mongo = mongo;
		this.guests = guests;
		this.responses = responses;
	}

	@BeforeEach
	void setUp() {
		for (String collection : List.of("events", "users", "responses", "event_comments", "auth_tokens")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		mail.reset();
		when(clock.instant()).thenReturn(NOW);
		for (String id : List.of(HOST, GUEST)) {
			mongo.insert(UserTestFixtures.verified(id, "Cuenta " + id, email(id), "unused-test-hash", "UTC"));
		}
	}

	@ParameterizedTest
	@EnumSource(EventStatus.class)
	void deletesAllStates(EventStatus state) throws Exception {
		events.insert(event(state, null));
		mvc.perform(deleteOwned()).andExpect(status().isNoContent()).andExpect(content().string(""));
		assertGone();
		mvc.perform(deleteOwned()).andExpect(status().isNotFound());
	}

	@Test
	void deletesEveryDependentDocumentAndKeepsAccountsAndOtherEvents() throws Exception {
		Event target = published(true);
		Event other = events.insert(com.gtog.event.GuestTestFixtures.event(OTHER, EventStatus.PUBLISHED, null, guest(201)));
		assertThat(guests.bindGuestAccount(OTHER, token(other, 0), new GuestAccountLink(GUEST, email(GUEST)))).isTrue();
		responses.insert(new GuestResponse(EVENT, token(target, 0), List.of("yes-id"), NOW, NOW));
		mongo.getCollection("responses").insertOne(new Document("eventId", EVENT).append("guestToken", "historical")
				.append("availability", new Document("pollRevision", 1L).append("candidateDateIds", List.of())));
		responses.insert(new GuestResponse(OTHER, token(other, 0), List.of(other.getResponseOptions().getFirst().id()), NOW, NOW));
		seedComment(EVENT, false);
		seedComment(EVENT, true);
		seedComment(OTHER, true);
		mongo.getCollection("auth_tokens").insertOne(new Document("hash", "test-token-hash").append("userId", GUEST)
				.append("purpose", "PASSWORD_RESET"));
		mongo.getCollection("users").updateOne(new Document("_id", HOST),
				new Document("$set", new Document("emailSendsInWindow", 7)));
		var accounts = mongo.getCollection("users").find().into(new ArrayList<Document>());
		var tokens = mongo.getCollection("auth_tokens").find().into(new ArrayList<Document>());

		mvc.perform(get("/api/events").with(identity(HOST))).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2));
		mvc.perform(get("/api/participations").with(identity(GUEST))).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2));
		mvc.perform(get(invitation(target, 0))).andExpect(status().isOk());
		mvc.perform(get(joinPath())).andExpect(status().isOk());

		mvc.perform(deleteOwned()).andExpect(status().isNoContent());
		assertGone();
		mvc.perform(get("/api/events").with(identity(HOST))).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(OTHER))
				.andExpect(jsonPath("$.length()").value(1));
		mvc.perform(get("/api/participations").with(identity(GUEST))).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].eventId").value(OTHER)).andExpect(jsonPath("$.length()").value(1));
		mvc.perform(get(invitation(target, 0))).andExpect(status().isNotFound());
		mvc.perform(get(joinPath())).andExpect(status().isNotFound());
		mvc.perform(get(PARTICIPATION).with(identity(GUEST))).andExpect(status().isNotFound());
		assertThat(count("responses", OTHER)).isEqualTo(1);
		assertThat(count("event_comments", OTHER)).isEqualTo(1);
		assertThat(mongo.getCollection("users").find().into(new ArrayList<Document>())).containsExactlyInAnyOrderElementsOf(accounts);
		assertThat(mongo.getCollection("auth_tokens").find().into(new ArrayList<Document>())).containsExactlyInAnyOrderElementsOf(tokens);
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void rejectsMissingSessionCsrfAndUnknownOrForeignEvents() throws Exception {
		published(false);
		var child = seedComment(EVENT, true);
		mvc.perform(delete(PATH).with(csrf())).andExpect(status().isUnauthorized());
		mvc.perform(delete(PATH).with(identity(HOST))).andExpect(status().isForbidden());
		mvc.perform(delete(PATH).with(identity(HOST)).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
		String foreign = missing(delete(PATH).with(identity(GUEST)).with(csrf()));
		assertThat(events.findById(EVENT)).isPresent();
		assertThat(mongo.getCollection("event_comments").find(new Document("_id", child)).first()).isNotNull();
		mvc.perform(deleteOwned()).andExpect(status().isNoContent());
		assertThat(missing(delete(PATH).with(identity(GUEST)).with(csrf()))).isEqualTo(foreign);
		mvc.perform(delete("/api/events/opaque-missing-id").with(identity(HOST)).with(csrf())).andExpect(status().isNotFound());
	}

	@Test
	void rollsBackEventAndBothCollectionsWhenTheLastCleanupFails() throws Exception {
		var event = published(false);
		responses.insert(new GuestResponse(EVENT, token(event, 0), List.of("no-id"), NOW, NOW));
		seedComment(EVENT, false);
		doAnswer(call -> {
			call.callRealMethod();
			throw new IllegalStateException("simulated cleanup failure");
		}).when(comments).deleteByEventId(EVENT);
		mvc.perform(deleteOwned()).andExpect(status().isInternalServerError());
		assertThat(events.findById(EVENT)).isPresent();
		assertThat(count("responses", EVENT)).isEqualTo(1);
		assertThat(count("event_comments", EVENT)).isEqualTo(1);
		assertThat(mail.attempts()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void aLateCancellationCannotRecreateTheEventEvenWithoutVersion(boolean legacy) throws Exception {
		published(false);
		if (legacy) {
			mongo.getCollection("events").updateOne(new Document("_id", EVENT), new Document("$unset", new Document("version", "")));
		}
		var gate = new Gate();
		doAnswer(gate::pause).when(events).updateExisting(argThat(value -> value.getId().equals(EVENT)));
		var cancellation = json(post(PATH + "/cancel").with(identity(HOST)).with(csrf()), "{\"reason\":\"Cancelado\"}");
		try (var executor = Executors.newSingleThreadExecutor()) {
			var inFlight = executor.submit(() -> execute(cancellation));
			try {
				gate.awaitArrival();
				mvc.perform(deleteOwned()).andExpect(status().isNoContent());
			} finally { gate.release(); }
			assertThat(inFlight.get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(409);
		}
		assertGone();
	}

	@Test
	void anExistingLegacyEventCanBeUpdatedWithoutInserting() throws Exception {
		published(false);
		mongo.getCollection("events").updateOne(new Document("_id", EVENT), new Document("$unset", new Document("version", "")));
		mvc.perform(json(post(PATH + "/cancel").with(identity(HOST)).with(csrf()), "{\"reason\":\"Cancelado\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
		assertThat(events.findById(EVENT).orElseThrow().getVersion()).isZero();
	}

	enum Writer { JOIN, INDIVIDUAL_RESPONSE, PARTICIPATION_RESPONSE, HOST_COMMENT, LINK_COMMENT, PARTICIPATION_COMMENT }

	static Stream<Arguments> competingWrites() {
		return Stream.of(Writer.values()).flatMap(writer -> Stream.of(Arguments.of(writer, true), Arguments.of(writer, false)));
	}

	@ParameterizedTest(name = "{0}, delete first={1}")
	@MethodSource("competingWrites")
	void deleteAndEveryDependentWriterLeaveNoOrphans(Writer writer, boolean deleteFirst) throws Exception {
		var event = published(true);
		var gate = new Gate();
		if (!deleteFirst) { doAnswer(gate::pause).when(events).deleteOwned(EVENT, HOST); }
		else if (writer == Writer.JOIN) { doAnswer(gate::pause).when(publicLinks).tryAddGuest(any(), eq(JOIN), any(), any()); }
		else { doAnswer(gate::pause).when(events).fenceDependentWrite(argThat(value -> value.getId().equals(EVENT))); }

		var write = request(writer, event);
		try (var executor = Executors.newSingleThreadExecutor()) {
			var inFlight = executor.submit(() -> execute(deleteFirst ? write : deleteOwned()));
			try {
				gate.awaitArrival();
				if (deleteFirst) {
					mvc.perform(deleteOwned()).andExpect(status().isNoContent());
				} else {
					mvc.perform(write).andExpect(status().is(writer == Writer.INDIVIDUAL_RESPONSE
							|| writer == Writer.PARTICIPATION_RESPONSE ? 200 : 201));
					assertThat(count("responses", EVENT) + count("event_comments", EVENT)).isEqualTo(1);
				}
			} finally { gate.release(); }
			assertThat(inFlight.get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(deleteFirst ? 404 : 204);
		}
		assertGone();
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void recordingAnAlreadyAuthorizedMailCannotRecreateTheEvent() throws Exception {
		var event = published(false);
		var gate = new Gate();
		doAnswer(gate::pause).when(mail).send(any());
		var selection = new Document("guestIds", List.of(event.getGuests().getFirst().getId()));
		var sending = json(post(PATH + "/invitations/send").with(identity(HOST)).with(csrf()), selection.toJson());
		try (var executor = Executors.newSingleThreadExecutor()) {
			var inFlight = executor.submit(() -> execute(sending));
			try {
				gate.awaitArrival();
				mvc.perform(deleteOwned()).andExpect(status().isNoContent());
			} finally { gate.release(); }
			var result = inFlight.get(15, TimeUnit.SECONDS).getResponse();
			assertThat(result.getStatus()).isEqualTo(200);
			assertThat(JsonPath.parse(result.getContentAsString()).<Boolean>read("$.results[0].recorded")).isFalse();
		}
		assertThat(mail.attempts()).hasSize(1);
		assertGone();
	}

	@Test
	void individualGuestCleanupCanFinishAfterTheEventHasGone() throws Exception {
		var event = published(false);
		var guest = event.getGuests().getFirst();
		responses.insert(new GuestResponse(EVENT, guest.getToken(), List.of("yes-id"), NOW, NOW));
		var gate = new Gate();
		doAnswer(gate::pause).when(responseCleanup).deleteResponse(EVENT, guest.getToken());
		var deleteGuest = delete(PATH + "/guests/" + guest.getId()).param("confirmDeleteResponse", "true")
				.with(identity(HOST)).with(csrf());
		try (var executor = Executors.newSingleThreadExecutor()) {
			var inFlight = executor.submit(() -> execute(deleteGuest));
			try {
				gate.awaitArrival();
				mvc.perform(deleteOwned()).andExpect(status().isNoContent());
			} finally { gate.release(); }
			assertThat(inFlight.get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(204);
		}
		assertGone();
	}

	@Test
	void generatedOpenApiDescribesDeleteWithCombinedSessionAndCsrf() throws Exception {
		var path = "$.paths['/api/events/{id}'].delete";
		mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
				.andExpect(jsonPath(path + ".requestBody").doesNotExist())
				.andExpect(jsonPath(path + ".responses['204']").exists())
				.andExpect(jsonPath(path + ".responses['409']").exists())
				.andExpect(jsonPath(path + ".security[0].session").isArray())
				.andExpect(jsonPath(path + ".security[0].csrfCookie").isArray())
				.andExpect(jsonPath(path + ".security[0].csrfHeader").isArray());
	}

	private MockHttpServletRequestBuilder request(Writer writer, Event event) {
		String selection = "{\"scheduleVersion\":0,\"responseOptionIds\":[\"yes-id\"]}";
		return switch (writer) {
			case JOIN -> json(post(joinPath()), new Document("name", "Nueva").append("response", Document.parse(selection)).toJson());
			case INDIVIDUAL_RESPONSE -> json(put(invitation(event, 1) + "/response"), selection);
			case PARTICIPATION_RESPONSE -> json(put(PARTICIPATION + "/response").with(identity(GUEST)).with(csrf()), selection);
			case HOST_COMMENT -> comment(PATH).with(identity(HOST)).with(csrf());
			case LINK_COMMENT -> comment(invitation(event, 1));
			case PARTICIPATION_COMMENT -> comment(PARTICIPATION).with(identity(GUEST)).with(csrf());
		};
	}

	private Event published(boolean link) {
		var event = events.insert(event(EventStatus.PUBLISHED, null, guest(101), guest(102)));
		mongo.getCollection("events").updateOne(new Document("_id", EVENT), new Document("$set",
				new Document("publicInvitation", new Document("enabled", true).append("token", JOIN))));
		if (link) {
			assertThat(guests.bindGuestAccount(EVENT, token(event, 0), new GuestAccountLink(GUEST, email(GUEST)))).isTrue();
		}
		return event;
	}

	private String seedComment(String eventId, boolean visible) {
		var id = UUID.randomUUID().toString();
		mongo.getCollection("event_comments").insertOne(new Document("_id", id).append("eventId", eventId)
				.append("requestId", UUID.randomUUID().toString()).append("postingBucket", visible ? 2L : 1L)
				.append("authorType", "HOST").append("authorId", HOST).append("visible", visible));
		return id;
	}

	private long count(String collection, String eventId) {
		return mongo.getCollection(collection).countDocuments(new Document("eventId", eventId));
	}

	private void assertGone() {
		assertThat(mongo.getCollection("events").countDocuments(new Document("_id", EVENT))).isZero();
		assertThat(count("responses", EVENT)).isZero();
		assertThat(count("event_comments", EVENT)).isZero();
	}

	private String missing(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
	}

	private MvcResult execute(MockHttpServletRequestBuilder request) throws Exception { return mvc.perform(request).andReturn(); }
	private MockHttpServletRequestBuilder deleteOwned() { return delete(PATH).with(identity(HOST)).with(csrf()); }
	private String joinPath() { return "/api/invitations/join/" + JOIN; }
	private String invitation(Event event, int index) { return "/api/invitations/" + token(event, index); }
	private String token(Event event, int index) { return event.getGuests().get(index).getToken(); }
	private MockHttpServletRequestBuilder comment(String path) {
		return json(post(path + "/comments").header("Idempotency-Key", UUID.randomUUID()), "{\"text\":\"Un comentario\"}");
	}
	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
		return request.contentType("application/json").content(body);
	}
	private static String email(String id) { return id + "@example.com"; }
	private static org.springframework.test.web.servlet.request.RequestPostProcessor identity(String id) {
		return user(new AuthenticatedUser(id, "Cuenta " + id, email(id), "unused-test-hash", "UTC", true));
	}

	private static final class Gate {
		private final AtomicBoolean first = new AtomicBoolean(true);
		private final CountDownLatch arrived = new CountDownLatch(1);
		private final CountDownLatch resume = new CountDownLatch(1);

		Object pause(InvocationOnMock call) throws Throwable {
			if (first.getAndSet(false)) {
				arrived.countDown();
				assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
			}
			return call.callRealMethod();
		}

		void awaitArrival() throws InterruptedException { assertThat(arrived.await(15, TimeUnit.SECONDS)).isTrue(); }

		void release() { resume.countDown(); }
	}
}

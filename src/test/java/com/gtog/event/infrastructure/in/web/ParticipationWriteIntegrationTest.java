package com.gtog.event.infrastructure.in.web;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.GuestResponseStorageException;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.LinkVisibility;
import com.gtog.event.domain.port.out.EventGuestRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.ParticipantAccountWritePort;
import com.gtog.event.infrastructure.out.mail.CapturingEmailSenderAdapter;
import com.gtog.user.domain.model.AuthToken;
import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.gtog.event.InvitationTestFixtures.NOW;
import static com.gtog.event.ResponseTestFixtures.responseEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ParticipationWriteIntegrationTest {
	private static final String EMAIL = "participant@example.com";
	private static final String TOKEN = "A".repeat(43);
	private static final String JOIN_TOKEN = "J".repeat(43);
	private static final String EVENT = "event-id";
	private final MockMvc mvc;
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final EventGuestRepositoryPort guests;
	@MockitoSpyBean private GuestResponseRepositoryPort responses;
	private final CapturingEmailSenderAdapter mail;
	private final io.micrometer.core.instrument.MeterRegistry operationalMetrics;
	@MockitoBean private Clock clock;
	@MockitoSpyBean private UserRepositoryPort users;
	@MockitoSpyBean private ParticipantAccountWritePort accounts;
	private String first;
	private String second;

	ParticipationWriteIntegrationTest(MockMvc mvc, MongoTemplate mongo, EventRepositoryPort events,
			EventGuestRepositoryPort guests, CapturingEmailSenderAdapter mail,
			io.micrometer.core.instrument.MeterRegistry operationalMetrics) {
		this.mvc = mvc;
		this.mongo = mongo;
		this.events = events;
		this.guests = guests;
		this.mail = mail;
		this.operationalMetrics = operationalMetrics;
	}

	@BeforeEach
	void setUp() {
		for (String collection : List.of("events", "users", "responses", "event_comments", "auth_tokens")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		mail.reset();
		when(clock.instant()).thenReturn(NOW);
		var event = events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ALWAYS));
		first = event.getGuests().getFirst().getToken();
		second = event.getGuests().get(1).getToken();
		mongo.getCollection("events").updateOne(new Document("_id", EVENT), new Document("$set",
				new Document("publicInvitation", new Document("enabled", true).append("token", JOIN_TOKEN))));
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void activationWinningBeforeTheAccountWriteRejectsBothFirstResponseAndChange(boolean alreadyAnswered) throws Exception {
		var user = pending();
		assertThat(guests.bindGuestAccount(EVENT, first, new GuestAccountLink(user.getId(), EMAIL))).isTrue();
		if (alreadyAnswered) { perform(answer(first, "yes-id")).andExpect(status().isOk()); }
		double before = operationalMetrics.counter("gtog.operational.admitted", "operation", "PARTICIPATION_RESPONSE",
				"boundary", "HTTP").count();

		var reachedFence = new CountDownLatch(1);
		var activated = new CountDownLatch(1);
		var firstAttempt = new AtomicBoolean(true);
		doAnswer(call -> {
			if (firstAttempt.getAndSet(false)) {
				reachedFence.countDown();
				await(activated);
			}
			return call.callRealMethod();
		}).when(accounts).fenceAccount(any());

		try (var executor = Executors.newSingleThreadExecutor()) {
			var inFlight = executor.submit(() -> perform(answer(first, "no-id")));
			try {
				await(reachedFence);
				perform(activation(TOKEN, "Nombre definitivo")).andExpect(status().isOk());
			} finally { activated.countDown(); }
			inFlight.get(15, TimeUnit.SECONDS).andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("PARTICIPANT_AUTHENTICATION_REQUIRED"));
		}
		assertThat(operationalMetrics.counter("gtog.operational.admitted", "operation", "PARTICIPATION_RESPONSE",
				"boundary", "HTTP").count()).isEqualTo(before + 1);
		var response = responses.find(EVENT, first);
		if (alreadyAnswered) { assertThat(response.orElseThrow().responseOptionIds()).containsExactly("yes-id"); }
		else { assertThat(response).isEmpty(); }
		assertThat(mail.attempts()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void activationAndGuestWallWritesUseTheSameAccountLock(boolean deletion) throws Exception {
		var user = pending();
		assertThat(guests.bindGuestAccount(EVENT, first, new GuestAccountLink(user.getId(), EMAIL))).isTrue();
		String comments = invitation(first) + "/comments";
		MockHttpServletRequestBuilder write = comment(comments);
		if (deletion) {
			String id = com.jayway.jsonpath.JsonPath.read(perform(write).andExpect(status().isCreated())
					.andReturn().getResponse().getContentAsString(), "$.id");
			write = delete(comments + "/" + id);
		}
		final var wallRequest = write;
		var insideActivation = new CountDownLatch(1);
		var wallAtLock = new CountDownLatch(1);
		var finishActivation = new CountDownLatch(1);
		doAnswer(call -> {
			insideActivation.countDown();
			await(finishActivation);
			return call.callRealMethod();
		}).when(users).activate(eq(user.getId()), anyString(), any(), anyString(), anyString(), anyString());
		doAnswer(call -> {
			wallAtLock.countDown();
			return call.callRealMethod();
		}).when(accounts).withAccountLock(eq(user.getId()), any(Supplier.class));
		try (var executor = Executors.newFixedThreadPool(2)) {
			var activate = executor.submit(() -> perform(activation(TOKEN, "Nombre definitivo")));
			try {
				await(insideActivation);
				var wall = executor.submit(() -> perform(wallRequest));
				await(wallAtLock);
				finishActivation.countDown();
				activate.get(15, TimeUnit.SECONDS).andExpect(status().isOk());
				wall.get(15, TimeUnit.SECONDS).andExpect(status().isUnauthorized())
						.andExpect(jsonPath("$.code").value("PARTICIPANT_AUTHENTICATION_REQUIRED"));
			} finally { finishActivation.countDown(); }
		}
		perform(get(comments)).andExpect(status().isOk()).andExpect(jsonPath("$.canPost").value(false))
				.andExpect(jsonPath("$.items.length()").value(deletion ? 1 : 0));
	}

	@Test
	void activeAccountRequiresItsSessionAndCsrfAndUsesTheSessionIdentity() throws Exception {
		var user = pending();
		guests.bindGuestAccount(EVENT, first, new GuestAccountLink(user.getId(), EMAIL));
		perform(activation(TOKEN, "Nombre definitivo")).andExpect(status().isOk());
		perform(answer(first, "yes-id")).andExpect(status().isUnauthorized());
		MockHttpSession session = (MockHttpSession) perform(post("/api/auth/login").with(csrf())
				.content(new Document("email", EMAIL).append("password", "password12").toJson()))
				.andExpect(status().isOk()).andReturn().getRequest().getSession(false);
		perform(answer(first, "yes-id").session(session)).andExpect(status().isForbidden());
		perform(comment(invitation(first) + "/comments").session(session)).andExpect(status().isForbidden());
		perform(join("ignored@example.com", "yes-id").session(session)).andExpect(status().isForbidden());
		assertThat(responses.find(EVENT, first)).isEmpty();
		perform(join("ignored@example.com", "yes-id").session(session).with(csrf())).andExpect(status().isOk());
		assertThat(responses.find(EVENT, first)).isPresent();
		assertThat(users.findByEmail("ignored@example.com")).isEmpty();
		perform(comment(invitation(first) + "/comments").session(session).with(csrf())).andExpect(status().isCreated());
	}

	@Test
	void invalidJoinIsAtomicAndConcurrentSignupsUseOneAccountAndOnePlace() throws Exception {
		perform(join(EMAIL, "invalid")).andExpect(status().isUnprocessableContent());
		assertThat(users.findByEmail(EMAIL)).isEmpty();
		assertThat(mongo.getCollection("responses").countDocuments()).isZero();
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(2);
		assertThat(mail.attempts()).isEmpty();

		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var one = executor.submit(() -> { await(start); return perform(join(EMAIL, "yes-id")).andReturn(); });
			var two = executor.submit(() -> { await(start); return perform(join(EMAIL, "no-id")).andReturn(); });
			start.countDown();
			var firstResult = one.get(15, TimeUnit.SECONDS).getResponse();
			var secondResult = two.get(15, TimeUnit.SECONDS).getResponse();
			assertThat(List.of(firstResult.getStatus(), secondResult.getStatus())).containsExactlyInAnyOrder(200, 201);
			var acknowledgement = firstResult.getStatus() == 200 ? firstResult : secondResult;
			assertThat(acknowledgement.getHeader("Set-Cookie")).isNull();
			assertThat(acknowledgement.getContentAsString()).doesNotContain("invitationPath", EMAIL, "onlineAccess");
		}
		assertThat(mongo.getCollection("users").countDocuments(new Document("email", EMAIL))).isEqualTo(1);
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(3);
		assertThat(mongo.getCollection("responses").countDocuments()).isEqualTo(1);
		assertThat(mail.messages()).hasSize(1);
		String raw = mail.messages().getFirst().body().lines().filter(line -> line.startsWith("http"))
				.map(URI::create).findFirst().orElseThrow().getFragment().substring("token=".length());
		var preview = post("/api/auth/verify-email/preview").with(csrf()).content(new Document("token", raw).toJson());
		for (int attempt = 0; attempt < 2; attempt++) {
			perform(preview).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
					.andExpect(jsonPath("$.name").value("Invitada")).andExpect(jsonPath("$.email").value(EMAIL));
		}
		perform(activation(raw, " ")).andExpect(status().isUnprocessableContent());
		perform(activation(raw, "Nombre definitivo")).andExpect(status().isOk());
		perform(preview).andExpect(status().isBadRequest());
		assertThat(users.findByEmail(EMAIL).orElseThrow().getName()).isEqualTo("Nombre definitivo");
		assertThat(events.findById(EVENT).orElseThrow().getGuests().getLast().getName()).isEqualTo("Invitada");
	}

	@Test
	void emailPriorityLeavesThePersonalLinkAndHistoricalResponseIntact() throws Exception {
		var user = pending();
		guests.bindGuestAccount(EVENT, second, new GuestAccountLink(user.getId(), EMAIL));
		perform(answer(first, "yes-id")).andExpect(status().isOk());
		var legacy = new Document("eventId", EVENT).append("guestToken", first);
		mongo.getCollection("responses").updateOne(legacy, new Document("$set", new Document("email", "historical@example.com")));
		var before = mongo.getCollection("responses").find(legacy).first();
		perform(put(invitation(first) + "/response")
				.content(new Document("email", EMAIL).append("responseOptionIds", List.of("no-id")).toJson()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.response.responseOptionIds[0]").value("no-id"))
				.andExpect(jsonPath("$.invitationPath").doesNotExist()).andExpect(jsonPath("$.onlineAccess").doesNotExist())
				.andExpect(header().doesNotExist("Set-Cookie"));
		assertThat(mongo.getCollection("responses").find(legacy).first()).isEqualTo(before);
		assertThat(responses.find(EVENT, second).orElseThrow().responseOptionIds()).containsExactly("no-id");
		assertThat(events.findById(EVENT).orElseThrow().getGuests().getFirst().getAccountLink()).isNull();
		perform(answer(first, "no-id")).andExpect(status().isOk());
		assertThat(mongo.getCollection("responses").find(legacy).first().getString("email")).isEqualTo("historical@example.com");
	}

	@Test
	void personalTokenCanLinkAnUnchangeableAnswerWithoutReplacingIt() throws Exception {
		mongo.getCollection("events").updateOne(new Document("_id", EVENT), new Document("$set", new Document("allowResponseChange", false)));
		perform(answer(first, "yes-id")).andExpect(status().isOk());
		var original = responses.find(EVENT, first).orElseThrow();
		var path = invitation(first) + "/response";
		perform(put(path).content(new Document("email", EMAIL).append("responseOptionIds", List.of("no-id")).toJson()))
				.andExpect(status().isConflict());
		assertThat(users.findByEmail(EMAIL)).isEmpty();
		perform(put(path).content(new Document("email", EMAIL).append("responseOptionIds", List.of("yes-id")).toJson()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.myResponse.responseOptionIds[0]").value("yes-id"));
		assertThat(responses.find(EVENT, first)).contains(original);
		assertThat(events.findById(EVENT).orElseThrow().getGuests().getFirst().getAccountLink().identityEmail()).isEqualTo(EMAIL);
		assertThat(mail.messages()).hasSize(1);
	}

	@Test
	void storageFailureRollsBackThePendingAccountGuestAndResponse() throws Exception {
		doThrow(new GuestResponseStorageException()).when(responses).upsert(any());
		perform(join(EMAIL, "yes-id")).andExpect(status().isInternalServerError());
		assertThat(users.findByEmail(EMAIL)).isEmpty();
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(2);
		assertThat(mongo.getCollection("responses").countDocuments()).isZero();
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void queueFailureAfterCommitPreservesTheResponse() throws Exception {
		doAnswer(call -> {
			assertThat(users.findByEmail(EMAIL)).isPresent();
			assertThat(mongo.getCollection("responses").countDocuments()).isEqualTo(1);
			throw new IllegalStateException("simulated queue failure");
		}).when(accounts).requestVerification(EMAIL);
		perform(join(EMAIL, "yes-id")).andExpect(status().isCreated());
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(3);
		assertThat(mail.attempts()).isEmpty();
		perform(join(EMAIL, "no-id")).andExpect(status().isOk());
		verify(accounts, times(1)).requestVerification(EMAIL);
	}

	@Test
	void pendingAccountReceivesAReminderOnlyForANewEvent() throws Exception {
		perform(join(EMAIL, "yes-id")).andExpect(status().isCreated());
		when(clock.instant()).thenReturn(NOW.plusSeconds(301));
		perform(join(EMAIL, "no-id")).andExpect(status().isOk());
		assertThat(mail.messages()).hasSize(1);

		var extraToken = "K".repeat(43);
		var newEvent = mongo.getCollection("events").find(new Document("_id", EVENT)).first();
		newEvent.put("_id", "other-event");
		newEvent.put("publicInvitation", new Document("enabled", true).append("token", extraToken));
		newEvent.put("guests", List.of());
		mongo.getCollection("events").insertOne(newEvent);
		perform(join(extraToken, EMAIL, "yes-id")).andExpect(status().isCreated());
		assertThat(mail.messages()).hasSize(2);
		assertThat(mongo.getCollection("users").countDocuments(new Document("email", EMAIL))).isEqualTo(1);
		perform(join(extraToken, EMAIL, "no-id")).andExpect(status().isOk());
		assertThat(mail.messages()).hasSize(2);
	}

	private User pending() {
		var user = User.pendingRegistration("Preliminar", EMAIL);
		users.insertPendingIfAbsent(user);
		assertThat(users.storeVerificationToken(user.getId(), AuthToken.hash(TOKEN), NOW.plusSeconds(3600))).isTrue();
		return user;
	}

	private static String invitation(String token) { return "/api/invitations/" + token; }

	private static MockHttpServletRequestBuilder answer(String token, String option) {
		return put(invitation(token) + "/response").content(new Document("responseOptionIds", List.of(option)).toJson());
	}

	private static MockHttpServletRequestBuilder activation(String token, String name) {
		return post("/api/auth/verify-email").with(csrf()).content(new Document("token", token).append("name", name)
				.append("newPassword", "password12").append("timeZone", "UTC").toJson());
	}

	private static MockHttpServletRequestBuilder comment(String path) {
		return post(path).header("Idempotency-Key", UUID.randomUUID()).content(new Document("text", "Comentario").toJson());
	}

	private static MockHttpServletRequestBuilder join(String email, String option) {
		return join(JOIN_TOKEN, email, option);
	}

	private static MockHttpServletRequestBuilder join(String token, String email, String option) {
		return post("/api/invitations/join/" + token).content(new Document("name", "Invitada").append("email", email)
				.append("response", new Document("responseOptionIds", List.of(option))).toJson());
	}

	private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.contentType("application/json"));
	}

	private static void await(CountDownLatch latch) throws InterruptedException {
		assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
	}
}

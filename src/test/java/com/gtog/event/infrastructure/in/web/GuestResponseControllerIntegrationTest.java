package com.gtog.event.infrastructure.in.web;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.GuestResponseStorageException;
import com.gtog.event.domain.model.LinkVisibility;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.model.ResponseChangeNotAllowedException;
import com.gtog.event.infrastructure.out.persistence.EventMongoRepository;
import com.gtog.event.infrastructure.out.persistence.GuestResponseDocument;
import static com.gtog.event.InvitationTestFixtures.NOW;
import static com.gtog.event.InvitationTestFixtures.URL;
import static com.gtog.event.InvitationTestFixtures.PASSWORD;
import static com.gtog.event.InvitationTestFixtures.ROOM;
import static com.gtog.event.InvitationTestFixtures.INSTRUCTIONS;
import static com.gtog.event.ResponseTestFixtures.responseEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "local"})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@ExtendWith(OutputCaptureExtension.class)
class GuestResponseControllerIntegrationTest {
	private static final LocalDateTime DEADLINE = LocalDateTime.of(2027, 1, 1, 17, 0);
	private final MockMvc mvc;
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final EventMongoRepository eventDocuments;
	private final GuestResponseRepositoryPort responses;
	@MockitoBean private Clock clock;
	private String token;

	GuestResponseControllerIntegrationTest(MockMvc mvc, MongoTemplate mongo, EventRepositoryPort events,
			EventMongoRepository eventDocuments, GuestResponseRepositoryPort responses) {
		this.mvc = mvc;
		this.mongo = mongo;
		this.events = events;
		this.eventDocuments = eventDocuments;
		this.responses = responses;
	}

	@BeforeEach
	void setUp() {
		eventDocuments.deleteAll();
		mongo.remove(new Query(), com.gtog.user.infrastructure.out.persistence.UserDocument.class);
		mongo.remove(new Query(), GuestResponseDocument.class);
		fixed(NOW);
		token = responseEvent(EventStatus.PUBLISHED, false, null).getGuests().getFirst().getToken();
	}

	@Test
	void acceptsAPublicPutWithoutSessionOrCsrfAndDoesNotExposeEmailOrOtherGuests(CapturedOutput output) throws Exception {
		Event event = seed(EventStatus.PUBLISHED, false, null);
		var result = respond("yes-id", null, "response-only@example.com");
		assertThat(result.getResponse().getStatus()).isEqualTo(200);
		assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
		assertThat(events.findById(event.getId()).orElseThrow().getGuests().getFirst().getAccountLink().identityEmail())
				.isEqualTo("response-only@example.com");
		String body = result.getResponse().getContentAsString();
		assertThat(body).contains("yes-id", "answeredAt", "updatedAt");
		assertThat(body).doesNotContain(token, "response-only@example.com", "host-1",
				event.getGuests().get(1).getToken(), event.getGuests().get(1).getEmail(), event.getGuests().get(1).getName());
		String getBody = mvc.perform(get(invitationPath())).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.myResponse.responseOptionIds[0]").value("yes-id"))
				.andExpect(jsonPath("$.myResponse.comment").doesNotHaveJsonPath())
				.andExpect(jsonPath("$.myResponse.answeredAt").value(NOW.toString()))
				.andExpect(jsonPath("$.myResponse.updatedAt").value(NOW.toString()))
				.andExpect(jsonPath("$.myResponse.email").doesNotExist())
				.andExpect(jsonPath("$.canChangeResponse").value(false)).andReturn().getResponse().getContentAsString();
		assertThat(getBody).doesNotContain(token, "response-only@example.com", "host-1",
				event.getGuests().get(1).getToken(), event.getGuests().get(1).getEmail(), event.getGuests().get(1).getName());
		assertThat(output.getAll()).doesNotContain(token, "Private comment", "response-only@example.com");
		assertThat(events.findById(event.getId()).orElseThrow().getVersion()).isEqualTo(1L);
	}

	@Test
	void aDuplicateReturns409WithoutLeakingItsTokenInTheBodyOrLogs(CapturedOutput output) throws Exception {
		seed(EventStatus.PUBLISHED, false, null);
		assertThat(respond("yes-id", null, "first-private@example.com").getResponse().getStatus()).isEqualTo(200);
		var duplicate = respond("no-id", null, "first-private@example.com");
		assertProblem(duplicate, 409);
		assertThat(duplicate.getResponse().getContentAsString()).contains("Response changes are not allowed")
				.doesNotContain(token, "first-private@example.com", "second-private@example.com", "E11000");
		assertThat(output.getAll()).doesNotContain(token, "first-private@example.com", "second-private@example.com", "E11000");
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(1);
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly("yes-id");
	}

	@Test
	void writesAndReplacesTheEntireSelectionAndSharesConfirmationWithTheCalendar() throws Exception {
		events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		var first = respondWithBody("""
				{"responseOptionIds":["no-id","yes-id"],"email":"private@example.com"}
				""");
		assertThat(first.getResponse().getStatus()).isEqualTo(200);
		assertThat(first.getResponse().getContentAsString()).contains(URL).doesNotContain("private@example.com");
		mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(jsonPath("$.myResponse.responseOptionIds[0]").value("no-id"))
				.andExpect(jsonPath("$.myResponse.responseOptionIds[1]").value("yes-id"))
				.andExpect(jsonPath("$.myResponse.responseOptionId").doesNotHaveJsonPath());
		assertThat(mvc.perform(get(invitationPath() + "/calendar")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString()).contains(URL);

		fixed(NOW.plusSeconds(1));
		assertThat(respondWithBody("""
				{"responseOptionIds":["no-id"]}
				""").getResponse().getStatus()).isEqualTo(200);
		var stored = responses.find("event-id", token).orElseThrow();
		assertThat(stored.responseOptionIds()).containsExactly("no-id");
		assertThat(stored.answeredAt()).isEqualTo(NOW);
		assertThat(stored.updatedAt()).isEqualTo(NOW.plusSeconds(1));
		assertConfirmationAccess(false);
		assertThat(mvc.perform(get(invitationPath() + "/calendar")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString()).doesNotContain(URL);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = {"[]", "[\"yes-id\",\"yes-id\"]", "[\"yes-id\",\"unknown\"]", "[null]", "null"})
	void rejectsAnInvalidSelectionWithoutWriting(String selection) throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		assertProblem(respondWithBody("{\"responseOptionIds\":" + selection + "}"), 422);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"responseOptionIds\":[\"yes-id\"],\"responseOptionId\":\"no-id\"}",
			"{\"responseOptionIds\":null,\"responseOptionId\":\"no-id\"}",
			"{\"responseOptionIds\":[\"yes-id\"],\"responseOptionId\":null}"})
	void rejectsAmbiguousBodiesEvenWhenOneFieldIsNull(String body) throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		assertProblem(respondWithBody(body), 400);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isZero();
	}

	@Test
	void legacyAndMixedBsonUseTheSamePrecedenceForReadsAndOptionUsage() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		mongo.getCollection("responses").insertOne(legacyResponse("yes-id"));
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly("yes-id");
		assertThat(responses.findAnsweredOptionIds("event-id")).containsExactly("yes-id");
		mongo.getCollection("responses").updateOne(new Document("guestToken", token),
				new Document("$set", new Document("responseOptionIds", List.of("no-id"))));
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly("no-id");
		assertThat(responses.findByEventIds(java.util.Set.of("event-id")).getFirst().responseOptionIds())
				.containsExactly("no-id");
		assertThat(responses.findAnsweredOptionIds("event-id")).containsExactly("no-id");

		assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(200);
		var raw = mongo.getCollection("responses").find(new Document("guestToken", token)).first();
		assertThat(raw).doesNotContainKey("responseOptionId").containsEntry("responseOptionIds", List.of("yes-id"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"null", "[]", "\"no-id\"", "[1]", "[\"no-id\",\"no-id\"]"})
	void rejectsAnInvalidCanonicalBsonFieldEvenWithAValidLegacyValue(String value) throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		Object rawValue = Document.parse("{\"value\":" + value + "}").get("value");
		mongo.getCollection("responses").insertOne(legacyResponse("yes-id").append("responseOptionIds", rawValue));
		assertThatThrownBy(() -> responses.find("event-id", token)).isInstanceOf(GuestResponseStorageException.class);
		assertThatThrownBy(() -> responses.findByEventIds(java.util.Set.of("event-id")))
				.isInstanceOf(GuestResponseStorageException.class);
		assertThatThrownBy(() -> responses.findAnsweredOptionIds("event-id"))
				.isInstanceOf(GuestResponseStorageException.class);
		mvc.perform(get(invitationPath())).andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.instance").value("/api/invitations"));
	}

	private Document legacyResponse(String option) {
		return new Document("eventId", "event-id").append("guestToken", token).append("responseOptionId", option)
				.append("answeredAt", java.util.Date.from(NOW)).append("updatedAt", java.util.Date.from(NOW));
	}

	private MvcResult respondWithBody(String body) throws Exception {
		return mvc.perform(put(responsePath()).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
	}

	@Test
	void duplicateTranslationDoesNotRetainTheDriverCauseOrItsMessage() {
		Event event = seed(EventStatus.PUBLISHED, false, null);
		var r = com.gtog.event.domain.model.GuestResponse.create(event, token, List.of("yes-id"), NOW);
		responses.insert(r);
		assertThatThrownBy(() -> responses.insert(r)).isInstanceOf(ResponseChangeNotAllowedException.class)
				.hasNoCause().hasMessage("Response changes are not allowed");
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void aDuplicateOnAnotherIndexIsNotMisreportedAsAResponseConflict(boolean allowChange, CapturedOutput output) throws Exception {
		seed(EventStatus.PUBLISHED, allowChange, null);
		mongo.indexOps(GuestResponseDocument.class).createIndex(new Index().on("responseOptionIds", Sort.Direction.ASC).unique().named("test_other_unique"));
		try {
			assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(200);
			token = responseEvent(EventStatus.PUBLISHED, false, null).getGuests().get(1).getToken();
			var otherDuplicate = respond("yes-id", null, null);
			assertProblem(otherDuplicate, 500);
			assertThat(otherDuplicate.getResponse().getContentAsString()).doesNotContain(token, "E11000");
			assertThat(output.getAll()).doesNotContain(token, "E11000");
		} finally { mongo.indexOps(GuestResponseDocument.class).dropIndex("test_other_unique"); }
	}

	@Test
	void allowedChangesPreserveAnsweredAtAndUpdateTheRestAtomically() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		assertThat(respond("yes-id", null, "first@example.com").getResponse().getStatus()).isEqualTo(200);
		fixed(NOW.plusSeconds(1));
		assertThat(respond("no-id", " ", null).getResponse().getStatus()).isEqualTo(200);
		var stored = responses.find("event-id", token).orElseThrow();
		assertThat(stored.responseOptionIds()).containsExactly("no-id");
		assertThat(mongo.getCollection("responses").find(new org.bson.Document("guestToken", token)).first()).doesNotContainKey("email");
		assertThat(stored.answeredAt()).isEqualTo(NOW);
		assertThat(stored.updatedAt()).isEqualTo(NOW.plusSeconds(1));
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(1);
		mvc.perform(get(invitationPath())).andExpect(status().isOk()).andExpect(jsonPath("$.canChangeResponse").value(true));
	}

	@Test
	void getWithoutAResponseOmitsMyResponseAndDoesNotOfferAChange() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		mvc.perform(get(invitationPath())).andExpect(status().isOk()).andExpect(jsonPath("$.myResponse").doesNotExist())
				.andExpect(jsonPath("$.canChangeResponse").value(false));
	}

	@Test
	void getShowsConfirmationAccessAfterAnAttendanceResponse() throws Exception {
		events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		var result = respond("yes-id", null, null);
		assertThat(result.getResponse().getStatus()).isEqualTo(200);
		assertThat(result.getResponse().getContentAsString()).contains(URL, PASSWORD, ROOM, INSTRUCTIONS);
		assertConfirmationAccess(true);
	}

	@Test
	void getHidesConfirmationAccessAfterANonAttendanceResponse() throws Exception {
		events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		var result = respond("no-id", null, null);
		assertThat(result.getResponse().getStatus()).isEqualTo(200);
		assertThat(result.getResponse().getContentAsString()).doesNotContain(URL, PASSWORD, ROOM, INSTRUCTIONS);
		assertConfirmationAccess(false);
	}

	@Test
	void changingAttendanceShowsAndHidesConfirmationAccessOnTheNextGet() throws Exception {
		events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		assertThat(respond("no-id", null, null).getResponse().getStatus()).isEqualTo(200);
		assertConfirmationAccess(false);
		assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(200);
		assertConfirmationAccess(true);
		assertThat(respond("no-id", null, null).getResponse().getStatus()).isEqualTo(200);
		assertConfirmationAccess(false);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(1);
	}

	@Test
	void getTreatsAResponseToAnAbsentOptionAsUnconfirmedWithoutFailing() throws Exception {
		events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		responses.insert(new com.gtog.event.domain.model.GuestResponse("event-id", token, List.of("removed-option"), NOW, NOW));
		assertConfirmationAccess(false);
		mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(jsonPath("$.myResponse.responseOptionIds[0]").value("removed-option"));
		assertProblem(respondWithBody("""
				{"responseOptionIds":["yes-id","removed-option"]}
				"""), 422);
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly("removed-option");
	}

	@Test
	void anotherGuestsConfirmationDoesNotExposeTheMeetingOrTheirResponse() throws Exception {
		Event event = events.insert(responseEvent(EventStatus.PUBLISHED, true, null, LinkVisibility.ON_CONFIRMATION));
		var other = event.getGuests().get(1);
		responses.insert(new com.gtog.event.domain.model.GuestResponse("event-id", other.getToken(), List.of("yes-id"), NOW, NOW));
		String body = mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(jsonPath("$.myResponse").doesNotExist()).andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain(URL, PASSWORD, ROOM, INSTRUCTIONS, other.getName(), other.getEmail(),
				other.getToken(), "Other private comment", "other-response@example.com");
		token = other.getToken();
		assertConfirmationAccess(true);
	}

	@ParameterizedTest
	@EnumSource(value = EventStatus.class, names = {"CANCELLED", "FINISHED"})
	void getHidesConfirmationAccessInClosedStatesEvenForAnAttendanceResponse(EventStatus state) throws Exception {
		events.insert(responseEvent(state, true, null, LinkVisibility.ON_CONFIRMATION));
		responses.insert(new com.gtog.event.domain.model.GuestResponse("event-id", token, List.of("yes-id"), NOW, NOW));
		assertConfirmationAccess(false);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void simultaneousPutsRespectTheAtomicWritePolicy(boolean allowChange) throws Exception {
		seed(EventStatus.PUBLISHED, allowChange, null);
		CyclicBarrier barrier = new CyclicBarrier(2);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var a = executor.submit(() -> {
				barrier.await(10, TimeUnit.SECONDS);
				return respondWithBody("""
						{"responseOptionIds":["yes-id","no-id"]}
						""").getResponse().getStatus();
			});
			var b = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return respond("no-id", null, null).getResponse().getStatus(); });
			assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
					.containsExactlyInAnyOrderElementsOf(allowChange ? List.of(200, 200) : List.of(200, 409));
		}
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(1);
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds())
				.isIn(List.of("yes-id", "no-id"), List.of("no-id"));
	}

	@ParameterizedTest
	@ValueSource(ints = {-1, 0, 1})
	void deadlineAppliesToTheFirstResponseAndIncludesTheExactThreshold(int offset) throws Exception {
		seed(EventStatus.PUBLISHED, true, DEADLINE);
		fixed(Instant.parse("2027-01-01T16:00:00Z").plusSeconds(offset));
		var result = respond("yes-id", null, null);
		assertThat(result.getResponse().getStatus()).isEqualTo(offset <= 0 ? 200 : 409);
		if (offset > 0) { assertProblem(result, 409); }
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(offset <= 0 ? 1 : 0);
	}

	static java.util.stream.Stream<Arguments> responsePermissionCases() {
		Instant deadline = Instant.parse("2027-01-01T16:00:00Z");
		Instant end = Instant.parse("2027-01-01T19:00:00Z");
		return java.util.stream.Stream.of(
				Arguments.of("first response, open window, changes disabled", EventStatus.PUBLISHED, false, false, null, NOW, true),
				Arguments.of("first response, open window, changes enabled", EventStatus.PUBLISHED, false, true, null, NOW, true),
				Arguments.of("first response, deadline expired", EventStatus.PUBLISHED, false, true, DEADLINE, deadline.plusSeconds(1), false),
				Arguments.of("first response, exact deadline", EventStatus.PUBLISHED, false, true, DEADLINE, deadline, true),
				Arguments.of("first response, before event end", EventStatus.PUBLISHED, false, true, null, end.minusSeconds(1), true),
				Arguments.of("first response, exact event end", EventStatus.PUBLISHED, false, true, null, end, false),
				Arguments.of("first response, after event end", EventStatus.PUBLISHED, false, true, null, end.plusSeconds(1), false),
				Arguments.of("existing response, changes disabled", EventStatus.PUBLISHED, true, false, null, NOW, false),
				Arguments.of("existing response, changes enabled", EventStatus.PUBLISHED, true, true, null, NOW, true),
				Arguments.of("existing response, deadline expired", EventStatus.PUBLISHED, true, true, DEADLINE, deadline.plusSeconds(1), false),
				Arguments.of("existing response, exact deadline", EventStatus.PUBLISHED, true, true, DEADLINE, deadline, true),
				Arguments.of("cancelled event", EventStatus.CANCELLED, false, true, null, NOW, false),
				Arguments.of("finished event", EventStatus.FINISHED, false, true, null, NOW, false));
	}

	@ParameterizedTest(name = "{0}") @MethodSource("responsePermissionCases")
	void canRespondMatchesThePublicPutWithTheSameFixedClock(String scenario, EventStatus state, boolean answered,
			boolean allowChanges, LocalDateTime deadline, Instant now, boolean expected) throws Exception {
		Event event = seed(state, allowChanges, deadline);
		if (answered) {
			responses.insert(com.gtog.event.domain.model.GuestResponse.create(event, token, List.of("yes-id"), NOW));
		}
		fixed(now);
		mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(jsonPath("$.canRespond").value(expected))
				.andExpect(jsonPath("$.canChangeResponse").value(answered && expected));
		var put = respond("no-id", null, null);
		assertThat(put.getResponse().getStatus()).as(scenario).isEqualTo(expected ? 200 : 409);
		if (expected) {
			var body = com.jayway.jsonpath.JsonPath.parse(put.getResponse().getContentAsString());
			assertThat(body.read("$.canRespond", Boolean.class)).isEqualTo(allowChanges);
			assertThat(body.read("$.canChangeResponse", Boolean.class)).isEqualTo(allowChanges);
		}
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isEqualTo(answered || expected ? 1 : 0);
	}

	@ParameterizedTest
	@ValueSource(ints = {-1, 0, 1})
	void deadlineAppliesToChangesAndToCanChangeResponse(int offset) throws Exception {
		seed(EventStatus.PUBLISHED, true, DEADLINE);
		assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(200);
		fixed(Instant.parse("2027-01-01T16:00:00Z").plusSeconds(offset));
		mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(jsonPath("$.canChangeResponse").value(offset <= 0));
		assertThat(respond("no-id", null, null).getResponse().getStatus()).isEqualTo(offset <= 0 ? 200 : 409);
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly(offset <= 0 ? "no-id" : "yes-id");
	}

	@ParameterizedTest
	@ValueSource(ints = {-1, 0, 1})
	void theEndOfTheEventIsExclusiveEvenWithoutADeadline(int offset) throws Exception {
		Event event = seed(EventStatus.PUBLISHED, true, null);
		fixed(event.endsAtInstant().plusSeconds(offset));
		assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(offset < 0 ? 200 : 409);
	}

	@Test
	void aChangeAtTheExactEndIsRejectedAndCanChangeIsFalse() throws Exception {
		Event event = seed(EventStatus.PUBLISHED, true, null);
		assertThat(respond("yes-id", null, null).getResponse().getStatus()).isEqualTo(200);
		fixed(event.endsAtInstant());
		assertProblem(respond("no-id", null, null), 409);
		mvc.perform(get(invitationPath())).andExpect(jsonPath("$.canChangeResponse").value(false));
		assertThat(responses.find("event-id", token).orElseThrow().responseOptionIds()).containsExactly("yes-id");
	}

	@ParameterizedTest
	@EnumSource(value = EventStatus.class, names = {"CANCELLED", "FINISHED"})
	void closedEventsRejectResponses(EventStatus state) throws Exception {
		seed(state, true, null);
		assertProblem(respond("yes-id", null, null), 409);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isZero();
		mvc.perform(get(invitationPath())).andExpect(status().isOk()).andExpect(jsonPath("$.canChangeResponse").value(false));
	}

	@Test
	void draftAndUnknownProduceExactlyTheSame404WithoutWritingOrLeaking(CapturedOutput output) throws Exception {
		seed(EventStatus.DRAFT, true, null);
		var draft = respond("yes-id", null, null);
		assertProblem(draft, 404);
		String known = token;
		token = "unknown-secret";
		var unknown = respond("yes-id", null, null);
		assertProblem(unknown, 404);
		assertThat(draft.getResponse().getContentAsString()).isEqualTo(unknown.getResponse().getContentAsString())
				.doesNotContain(known, token);
		assertThat(output.getAll()).doesNotContain(known, token);
		assertThat(mongo.count(new Query(), GuestResponseDocument.class)).isZero();
	}

	@Test
	void foreignOptionIs422() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		var anotherEvent = com.gtog.event.GuestTestFixtures.event("another-event", EventStatus.PUBLISHED, null);
		anotherEvent.replaceResponseOptions(List.of(
				new com.gtog.event.domain.model.ResponseOptionEdit(null, "Asisto", true),
				new com.gtog.event.domain.model.ResponseOptionEdit(null, "No asisto", false)), java.util.Set.of());
		events.insert(anotherEvent);
		assertProblem(respondWithBody(new Document("responseOptionIds",
				List.of("yes-id", anotherEvent.getResponseOptions().getFirst().id())).toJson()), 422);
	}

	@Test
	void legacyCommentIsRejectedWithoutWritingOrLoggingItsText(CapturedOutput output) throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		var result = respond("yes-id", "private-rejected-comment", null);
		assertProblem(result, 422);
		assertThat(result.getResponse().getContentAsString()).contains("RESPONSE_COMMENT_REMOVED")
				.doesNotContain("private-rejected-comment");
		assertThat(output.getAll()).doesNotContain(token, "private-rejected-comment");
		assertThat(responses.find("event-id", token)).isEmpty();
	}

	@Test
	void whitespaceLegacyCommentIsAcceptedWithoutStoringIt() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		assertThat(respond("yes-id", "  ", null).getResponse().getStatus()).isEqualTo(200);
		assertThat(mongo.getCollection("responses").find(new Document("guestToken", token)).first())
				.doesNotContainKey("comment");
	}

	@Test
	void invalidEmailIs422() throws Exception {
		seed(EventStatus.PUBLISHED, true, null);
		assertProblem(respond("yes-id", null, "invalid-email"), 422);
	}

	@Test
	void malformedJsonHasASanitized400AndDoesNotLogTheComment(CapturedOutput output) throws Exception {
		var result = mvc.perform(put(responsePath()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"comment\":\"private-malformed-comment\", invalid}")).andReturn();
		assertProblem(result, 400);
		assertThat(result.getResponse().getContentAsString()).doesNotContain(token, "private-malformed-comment");
		assertThat(output.getAll()).doesNotContain(token, "private-malformed-comment");
	}

	@Test
	void corsPreflightAllowsPutAndContentTypeWithoutSessionOrCsrf() throws Exception {
		mvc.perform(options(responsePath()).header("Origin", "http://localhost:4200")
				.header("Access-Control-Request-Method", "PUT").header("Access-Control-Request-Headers", "Content-Type"))
				.andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"))
				.andExpect(header().string("Access-Control-Allow-Methods", org.hamcrest.Matchers.containsString("PUT")))
				.andExpect(header().string("Access-Control-Allow-Headers", "Content-Type"));
	}

	@Test
	void createsBothResponseIndexesAtStartup() {
		var indexes = mongo.indexOps(GuestResponseDocument.class).getIndexInfo();
		assertThat(indexes).anySatisfy(index -> {
			assertThat(index.isUnique()).isTrue();
			assertThat(index.getIndexFields()).extracting(field -> field.getKey()).containsExactly("eventId", "guestToken");
		});
		assertThat(indexes).anySatisfy(index -> assertThat(index.getIndexFields()).extracting(field -> field.getKey()).containsExactly("eventId"));
	}

	@Test
	void documentsThePublicPutAndItsErrors() throws Exception {
		mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
				.andExpect(jsonPath("$.paths['/api/invitations/{token}/response'].put.responses['200']").exists())
				.andExpect(jsonPath("$.paths['/api/invitations/{token}/response'].put.responses['409']").exists())
				.andExpect(jsonPath("$.paths['/api/invitations/{token}/response'].put.responses['422']").exists())
				.andExpect(jsonPath("$.paths['/api/invitations/join/{joinToken}'].post.responses['401']").exists())
				.andExpect(jsonPath("$.paths['/api/invitations/{token}/comments'].post.responses['403']").exists())
				.andExpect(jsonPath("$.paths['/api/auth/verify-email/preview'].post.responses['200']").exists());
	}

	private Event seed(EventStatus state, boolean changes, LocalDateTime deadline) {
		return events.insert(responseEvent(state, changes, deadline));
	}
	private void fixed(Instant now) { when(clock.instant()).thenReturn(Clock.fixed(now, ZoneOffset.UTC).instant()); }
	private String invitationPath() { return "/api/invitations/" + token; }
	private String responsePath() { return invitationPath() + "/response"; }
	private MvcResult respond(String option, String comment, String email) throws Exception {
		String body = "{\"responseOptionId\":\"" + option + "\",\"comment\":" + text(comment) + ",\"email\":" + text(email) + "}";
		return mvc.perform(put(responsePath()).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
	}
	private String text(String value) { return value == null ? "null" : "\"" + value + "\""; }
	private void assertConfirmationAccess(boolean visible) throws Exception {
		String body = mvc.perform(get(invitationPath())).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.onlineAccessInfo.linkVisibility").value("ON_CONFIRMATION"))
				.andReturn().getResponse().getContentAsString();
		if (visible) {
			assertThat(body).contains(URL, PASSWORD, ROOM, INSTRUCTIONS);
		} else {
			assertThat(body).doesNotContain(URL, PASSWORD, ROOM, INSTRUCTIONS, "\"onlineAccess\"");
		}
	}
	private void assertProblem(MvcResult result, int status) throws Exception {
		assertThat(result.getResponse().getStatus()).isEqualTo(status);
		assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
		assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
		assertThat(result.getResponse().getContentAsString()).contains("\"instance\":\"/api/invitations\"").doesNotContain(token);
	}
}

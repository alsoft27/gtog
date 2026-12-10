package com.gtog.event.infrastructure.in.web;

import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.gtog.UserTestFixtures;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.InvitationStatus;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static com.gtog.event.InvitationTestFixtures.event;
import static com.gtog.event.InvitationTestFixtures.guest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.guests.public-link-max=1")
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@ExtendWith(OutputCaptureExtension.class)
class EventWallIntegrationTest {
	private static final Instant NOW = Instant.parse("2027-01-01T15:00:00Z");
	private static final String HOST_WALL = "/api/events/event-id/comments";
	private final int port;
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final PasswordEncoder passwords;
	private final HttpClient client = HttpClient.newHttpClient();
	@MockitoBean private Clock clock;
	@MockitoSpyBean private EventCommentRepositoryPort comments;
	private Map<String, String> host;
	private String first;
	private String second;

	EventWallIntegrationTest(@Value("${local.server.port}") int port, MongoTemplate mongo,
			EventRepositoryPort events, PasswordEncoder passwords) {
		this.port = port;
		this.mongo = mongo;
		this.events = events;
		this.passwords = passwords;
	}

	@BeforeEach
	void setUp() throws Exception {
		assertThat(mongo.getDb().getName()).isEqualTo("gtog_test");
		for (String collection : List.of("events", "event_comments", "responses", "users")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		time(NOW);
		mongo.insert(UserTestFixtures.verified("host-1", "Anfitrión", "host@example.com", passwords.encode("password12"), "UTC"));
		mongo.insert(UserTestFixtures.verified("host-2", "Otra persona", "other@example.com", passwords.encode("password12"), "UTC"));
		host = login("host@example.com");
		seed(EventStatus.PUBLISHED);
	}

	@AfterEach void close() { client.close(); }

	@Test
	void publishesAndReadsAsHostAndGuestWithoutChangingGuestOrResponseState() throws Exception {
		var original = storedEvent();
		var posted = post(first, Map.of(), UUID.randomUUID(), "  <strong>texto</strong> 🎉\r\nlínea  ");
		assertThat(posted.statusCode()).isEqualTo(201);
		var item = JsonPath.parse(posted.body());
		String id = item.read("$.id");
		assertThat(posted.headers().firstValue("location")).contains("comments/" + id);
		assertThat(posted.headers().firstValue("cache-control")).contains("no-store");
		assertThat(item.<Map<String, Object>>read("$")).containsOnlyKeys("id", "authorType", "authorName", "text", "createdAt", "canDelete");
		assertThat(item.<String>read("$.text")).isEqualTo("<strong>texto</strong> 🎉\nlínea");
		assertThat(item.<Boolean>read("$.canDelete")).isTrue();
		assertThat(post(HOST_WALL, host, UUID.randomUUID(), "Mensaje del anfitrión").statusCode()).isEqualTo(201);
		time(NOW.plusSeconds(10));
		assertThat(post(first, Map.of(), UUID.randomUUID(), "Otra publicación").statusCode()).isEqualTo(201);
		var hostPage = JsonPath.parse(send("GET", HOST_WALL, null, host).body());
		assertThat(hostPage.<List<Boolean>>read("$.items[*].canDelete")).containsExactly(true, true, true);
		var guestPage = send("GET", second, null, Map.of());
		assertThat(guestPage.statusCode()).isEqualTo(200);
		assertThat(guestPage.headers().firstValue("cache-control")).contains("no-store");
		assertThat(JsonPath.parse(guestPage.body()).<List<Boolean>>read("$.items[*].canDelete")).containsExactly(false, false, false);
		assertThat(JsonPath.parse(guestPage.body()).<List<String>>read("$.items[*].authorType")).contains("HOST", "GUEST");
		assertThat(guestPage.body()).doesNotContain("host@example.com", "host-1", token(first), token(second), "private101@example.com", "authorId");
		assertThat(storedEvent()).isEqualTo(original);
		assertThat(mongo.getCollection("responses").countDocuments()).isZero();
	}

	@Test
	void enforcesAuthenticationCsrfOwnershipAndNoAuthorImpersonation(CapturedOutput output) throws Exception {
		assertThat(send("GET", HOST_WALL, null, Map.of()).statusCode()).isEqualTo(401);
		assertThat(send("GET", HOST_WALL, null, login("other@example.com")).statusCode()).isEqualTo(404);
		assertThat(post(HOST_WALL, Map.of("Cookie", host.get("Cookie")), UUID.randomUUID(), "text").statusCode()).isEqualTo(403);
		var attempted = send("POST", first, new Document("text", "private-rejected-text").append("authorId", "host-1").toJson(),
				Map.of("Idempotency-Key", UUID.randomUUID().toString()));
		assertThat(attempted.statusCode()).isEqualTo(400);
		assertThat(attempted.body()).doesNotContain(token(first), "host-1", "private-rejected-text");
		assertThat(output.getAll()).doesNotContain(token(first), "private-rejected-text");
		assertThat(send("GET", "/api/invitations/unknown-token/comments", null, Map.of()).statusCode()).isEqualTo(404);
		assertThat(send("GET", first + "?limit=51", null, Map.of()).statusCode()).isEqualTo(400);
		assertThat(send("GET", first + "?cursor=broken", null, Map.of()).statusCode()).isEqualTo(400);
		assertThat(send("POST", first, "{\"text\":\"Falta clave\"}", Map.of()).statusCode()).isEqualTo(400);
		assertThat(post(first, Map.of(), UUID.randomUUID(), "🎉".repeat(501)).statusCode()).isEqualTo(422);
		assertThat(post(first, Map.of(), UUID.randomUUID(), "  \n  ").statusCode()).isEqualTo(422);
	}

	@Test
	void deletesOnlyOwnCommentsOrModeratesAndRetainsOnlyTheTechnicalMetadata() throws Exception {
		UUID key = UUID.randomUUID();
		String id = JsonPath.parse(post(first, Map.of(), key, "Texto que se borrará").body()).read("$.id");
		assertThat(send("DELETE", second + "/" + id, null, Map.of()).statusCode()).isEqualTo(404);
		assertThat(send("DELETE", first + "/" + id, null, Map.of()).statusCode()).isEqualTo(204);
		var tombstone = mongo.getCollection("event_comments").find(new Document("_id", id)).first();
		assertThat(tombstone).doesNotContainKeys("text", "authorName", "createdAt").containsEntry("visible", false);
		assertThat(code(post(first, Map.of(), key, "Texto que se borrará"))).isEqualTo("COMMENT_DELETED");
		var throttled = post(first, Map.of(), UUID.randomUUID(), "Nueva publicación");
		assertThat(throttled.statusCode()).isEqualTo(429);
		assertThat(throttled.headers().firstValue("Retry-After")).contains("10");
		assertThat(code(throttled)).isEqualTo("COMMENT_RATE_LIMIT");
		var crossOrigin = post(first, Map.of("Origin", "http://localhost:4200"), UUID.randomUUID(), "Otra petición");
		assertThat(crossOrigin.headers().firstValue("Access-Control-Expose-Headers").orElseThrow())
				.contains("Retry-After");
		time(NOW.plusSeconds(10));
		String newer = JsonPath.parse(post(first, Map.of(), UUID.randomUUID(), "Mensaje moderable").body()).read("$.id");
		var guestWithHostSession = send("DELETE", second + "/" + newer, null, host);
		assertThat(guestWithHostSession.statusCode()).isEqualTo(404);
		assertThat(send("DELETE", HOST_WALL + "/" + newer, null, host).statusCode()).isEqualTo(204);
		assertThat(JsonPath.parse(send("GET", first, null, Map.of()).body()).<List<Object>>read("$.items")).isEmpty();
	}

	@Test
	void resolvesConcurrentRetriesAndIndependentRequestsWithTheDatabaseIndexes() throws Exception {
		UUID key = UUID.randomUUID();
		var ids = concurrentPost(key, key);
		assertThat(ids).containsExactlyInAnyOrder(200, 201);
		assertThat(code(post(first, Map.of(), key, "Distinto"))).isEqualTo("COMMENT_IDEMPOTENCY_CONFLICT");
		time(NOW.plusSeconds(10));
		assertThat(concurrentPost(UUID.randomUUID(), UUID.randomUUID())).containsExactlyInAnyOrder(201, 429);
		assertThat(mongo.getCollection("event_comments").countDocuments()).isEqualTo(2);
		var indexes = mongo.getCollection("event_comments").listIndexes().into(new ArrayList<>());
		assertThat(indexes).anySatisfy(index -> assertThat(index).containsEntry("name", "event_comment_feed")
				.containsEntry("partialFilterExpression", new Document("visible", true)));
		for (String name : List.of("event_comment_request", "event_comment_bucket")) {
			assertThat(indexes).anySatisfy(index -> assertThat(index).containsEntry("name", name).containsEntry("unique", true));
		}
	}

	@Test
	void paginatesWithDeterministicTiesWhenTheCursorCommentIsRemovedAndANewOneArrives() throws Exception {
		String a = JsonPath.parse(post(first, Map.of(), UUID.randomUUID(), "uno").body()).read("$.id");
		String b = JsonPath.parse(post(second, Map.of(), UUID.randomUUID(), "dos").body()).read("$.id");
		var sorted = List.of(a, b).stream().sorted(java.util.Comparator.reverseOrder()).toList();
		var page = JsonPath.parse(send("GET", first + "?limit=1", null, Map.of()).body());
		String cursor = page.read("$.nextCursor");
		assertThat(page.<String>read("$.items[0].id")).isEqualTo(sorted.getFirst());
		assertThat(send("DELETE", HOST_WALL + "/" + sorted.getFirst(), null, host).statusCode()).isEqualTo(204);
		time(NOW.plusSeconds(1));
		assertThat(post(HOST_WALL, host, UUID.randomUUID(), "más reciente").statusCode()).isEqualTo(201);
		var continuation = JsonPath.parse(send("GET", first + "?limit=1&cursor=" + cursor, null, Map.of()).body());
		assertThat(continuation.<List<String>>read("$.items[*].id")).containsExactly(sorted.getLast());
		assertThat(continuation.<String>read("$.nextCursor")).isNull();
	}

	@Test
	void wallRemainsOpenAfterDeadlineEndAndInFinishedButCancelledOnlyAllowsReading() throws Exception {
		seed(EventStatus.DRAFT);
		assertThat(send("GET", first, null, Map.of()).statusCode()).isEqualTo(404);
		String draftId = JsonPath.parse(post(HOST_WALL, host, UUID.randomUUID(), "borrador").body()).read("$.id");
		assertThat(send("DELETE", HOST_WALL + "/" + draftId, null, host).statusCode()).isEqualTo(204);
		seed(EventStatus.PUBLISHED);
		time(NOW.plusSeconds(86_400));
		String publishedId = JsonPath.parse(post(first, Map.of(), UUID.randomUUID(), "Después del evento").body()).read("$.id");
		seed(EventStatus.FINISHED);
		assertThat(post(second, Map.of(), UUID.randomUUID(), "Finalizado").statusCode()).isEqualTo(201);
		assertThat(JsonPath.parse(send("GET", first, null, Map.of()).body()).<Boolean>read("$.canPost")).isTrue();
		seed(EventStatus.CANCELLED);
		var cancelled = JsonPath.parse(send("GET", first, null, Map.of()).body());
		assertThat(cancelled.<Boolean>read("$.canPost")).isFalse();
		assertThat(cancelled.<List<Boolean>>read("$.items[*].canDelete")).containsExactly(false, false);
		assertThat(code(post(first, Map.of(), UUID.randomUUID(), "Cancelado"))).isEqualTo("WALL_READ_ONLY");
		assertThat(send("DELETE", HOST_WALL + "/" + publishedId, null, host).statusCode()).isEqualTo(409);
		assertThat(send("DELETE", first + "/" + publishedId, null, Map.of()).statusCode()).isEqualTo(409);
	}

	@Test
	void onlyIndividualLinksGrantAccessAndPublicJoinRevocationKeepsAlreadyRegisteredGuests() throws Exception {
		var enabled = send("PUT", "/api/events/event-id/public-invitation", "{\"enabled\":true}", host);
		String key = ((String) JsonPath.parse(enabled.body()).read("$.path")).substring(3);
		String join = "/api/invitations/join/" + key;
		assertThat(send("GET", "/api/invitations/" + key + "/comments", null, Map.of()).statusCode()).isEqualTo(404);
		assertThat(send("POST", "/api/invitations/" + key + "/comments", "{\"text\":\"No inscrito\"}",
				Map.of("Idempotency-Key", UUID.randomUUID().toString())).statusCode()).isEqualTo(404);
		var joined = send("POST", join, "{\"name\":\"Nueva invitada\",\"response\":{\"responseOptionIds\":[\"yes-id\"]}}", Map.of());
		assertThat(joined.statusCode()).isEqualTo(201);
		String path = JsonPath.parse(joined.body()).read("$.invitationPath");
		String wall = "/api/invitations/" + path.substring(3) + "/comments";
		assertThat(code(send("POST", join, "{\"name\":\"Sin plaza\",\"response\":{\"responseOptionIds\":[\"yes-id\"]}}", Map.of()))).isEqualTo("PUBLIC_LINK_FULL");
		assertThat(send("GET", wall, null, Map.of()).statusCode()).isEqualTo(200);
		assertThat(send("PUT", "/api/events/event-id/public-invitation", "{\"enabled\":false}", host).statusCode()).isEqualTo(200);
		assertThat(post(wall, Map.of(), UUID.randomUUID(), "Sigo invitada").statusCode()).isEqualTo(201);
		assertThat(send("GET", wall, null, Map.of()).statusCode()).isEqualTo(200);
	}

	@Test
	void aKnownCommentIdFromAnotherEventCannotBeReadOrModeratedAcrossEvents() throws Exception {
		var otherGuest = guest(303, InvitationStatus.NOT_SENT, null);
		events.save(com.gtog.event.GuestTestFixtures.event("another-event", EventStatus.PUBLISHED, null, otherGuest));
		String otherWall = "/api/invitations/" + otherGuest.getToken() + "/comments";
		String id = JsonPath.parse(post(first, Map.of(), UUID.randomUUID(), "Mensaje de otro evento").body()).read("$.id");
		assertThat(send("DELETE", otherWall + "/" + id, null, Map.of()).statusCode()).isEqualTo(404);
		assertThat(send("DELETE", "/api/events/another-event/comments/" + id, null, host).statusCode()).isEqualTo(404);
		assertThat(JsonPath.parse(send("GET", otherWall, null, Map.of()).body()).<List<Object>>read("$.items")).isEmpty();
		assertThat(JsonPath.parse(send("GET", first, null, Map.of()).body()).<List<String>>read("$.items[*].id")).containsExactly(id);
	}

	@Test
	void preservesTheWallAcrossReschedulingAndKeepsLegacyResponseTextPrivate() throws Exception {
		String guestPath = first.substring(0, first.lastIndexOf('/'));
		assertThat(send("PUT", guestPath + "/response", """
				{"responseOptionIds":["yes-id","no-id"],"scheduleVersion":0}
				""", Map.of()).statusCode()).isEqualTo(200);
		var filter = new Document("guestToken", token(first));
		mongo.getCollection("responses").updateOne(filter, new Document("$set", new Document("comment", "Texto privado anterior")));
		assertThat(send("GET", guestPath, null, Map.of()).body()).doesNotContain("Texto privado anterior", "allowComment");
		assertThat(send("GET", "/api/events/event-id/dashboard", null, host).body()).doesNotContain("Texto privado anterior");
		assertThat(send("GET", first, null, Map.of()).body()).doesNotContain("Texto privado anterior");
		assertThat(mongo.getCollection("responses").find(filter).first()).containsEntry("comment", "Texto privado anterior");
		String id = JsonPath.parse(post(first, Map.of(), UUID.randomUUID(), "Permanece en el muro").body()).read("$.id");
		assertThat(send("PUT", "/api/events/event-id", """
				{"title":"Cena reprogramada","startDate":"2027-01-02","modality":"IN_PERSON",
				"timeZone":"Europe/Madrid","confirmResponseReset":true}
				""", host).statusCode()).isEqualTo(200);
		assertThat(mongo.getCollection("responses").countDocuments()).isZero();
		assertThat(JsonPath.parse(send("GET", first, null, Map.of()).body()).<List<String>>read("$.items[*].id")).containsExactly(id);
	}

	@Test
	void changingTheDatePollRoundPreservesTheWall() throws Exception {
		var created = send("POST", "/api/events", """
				{"eventType":"DATE_POLL","title":"Consulta","timeZone":"UTC","modality":"IN_PERSON",
				"responseDeadline":"2027-01-05T18:00:00","venue":{"placeName":"Sala","address":"Calle 1"},
				"datePoll":{"candidateDates":[{"date":"2027-01-06"},{"date":"2027-01-07"}]}}
				""", host);
		assertThat(created.statusCode()).isEqualTo(201);
		String id = JsonPath.parse(created.body()).read("$.id");
		String root = "/api/events/" + id;
		assertThat(send("POST", root + "/publish", null, host).statusCode()).isEqualTo(200);
		String commentId = JsonPath.parse(post(root + "/comments", host, UUID.randomUUID(), "Voy leyendo").body()).read("$.id");
		var edited = send("PUT", root + "/candidate-dates", """
				{"pollRevision":0,"candidateDates":[{"date":"2027-01-08"},{"date":"2027-01-09"}]}
				""", host);
		assertThat(edited.statusCode()).isEqualTo(200);
		assertThat(JsonPath.parse(edited.body()).<Integer>read("$.datePoll.pollRevision")).isOne();
		var wall = JsonPath.parse(send("GET", root + "/comments", null, host).body());
		assertThat(wall.<List<String>>read("$.items[*].id")).containsExactly(commentId);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void allowsAnAlreadyAuthorizedWriteToFinishButRejectsNewWritesAfterCancellationOrRevocation(boolean cancel) throws Exception {
		var authorized = new CountDownLatch(1);
		var stateChanged = new CountDownLatch(1);
		doAnswer(invocation -> {
			authorized.countDown();
			assertThat(stateChanged.await(10, TimeUnit.SECONDS)).isTrue();
			return invocation.callRealMethod();
		}).when(comments).insert(any(), any(), anyLong());
		try (var worker = Executors.newSingleThreadExecutor()) {
			var inFlight = worker.submit(() -> post(first, Map.of(), UUID.randomUUID(), "Ya autorizada"));
			try {
				assertThat(authorized.await(10, TimeUnit.SECONDS)).isTrue();
				if (cancel) {
					assertThat(send("POST", "/api/events/event-id/cancel", "{}", host).statusCode()).isEqualTo(200);
				} else {
					assertThat(send("DELETE", "/api/events/event-id/guests/guest-101", null, host).statusCode()).isEqualTo(204);
				}
			} finally {
				stateChanged.countDown();
			}
			assertThat(inFlight.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
		}
		assertThat(post(first, Map.of(), UUID.randomUUID(), "Posterior").statusCode()).isEqualTo(cancel ? 409 : 404);
		assertThat(send("GET", first, null, Map.of()).statusCode()).isEqualTo(cancel ? 200 : 404);
		assertThat(JsonPath.parse(send("GET", HOST_WALL, null, host).body()).<List<String>>read("$.items[*].text"))
				.containsExactly("Ya autorizada");
	}

	private List<Integer> concurrentPost(UUID a, UUID b) throws Exception {
		var barrier = new CyclicBarrier(2);
		try (var workers = Executors.newFixedThreadPool(2)) {
			var firstCall = workers.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return post(first, Map.of(), a, "Mismo texto").statusCode(); });
			var secondCall = workers.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return post(first, Map.of(), b, "Mismo texto").statusCode(); });
			return List.of(firstCall.get(15, TimeUnit.SECONDS), secondCall.get(15, TimeUnit.SECONDS));
		}
	}

	private void seed(EventStatus status) {
		mongo.getCollection("events").deleteMany(new Document());
		var event = events.save(event(status, null, guest(101, InvitationStatus.NOT_SENT, null), guest(202, InvitationStatus.NOT_SENT, null)));
		first = "/api/invitations/" + event.getGuests().getFirst().getToken() + "/comments";
		second = "/api/invitations/" + event.getGuests().getLast().getToken() + "/comments";
	}

	private String token(String wall) { return wall.split("/")[3]; }
	private String code(HttpResponse<String> response) { return JsonPath.parse(response.body()).read("$.code"); }
	private Document storedEvent() { return mongo.getCollection("events").find(new Document("_id", "event-id")).first(); }
	private void time(Instant now) { when(clock.instant()).thenReturn(now); }

	private Map<String, String> login(String email) throws Exception {
		String csrf = cookie(send("GET", "/actuator/health", null, Map.of()), "XSRF-TOKEN");
		var result = send("POST", "/api/auth/login", new Document("email", email).append("password", "password12").toJson(),
				Map.of("Cookie", "XSRF-TOKEN=" + csrf, "X-XSRF-TOKEN", csrf));
		assertThat(result.statusCode()).isEqualTo(200);
		return Map.of("Cookie", "XSRF-TOKEN=" + csrf + "; JSESSIONID=" + cookie(result, "JSESSIONID"), "X-XSRF-TOKEN", csrf);
	}

	private HttpResponse<String> post(String path, Map<String, String> auth, UUID requestId, String text) throws Exception {
		var headers = new java.util.HashMap<>(auth);
		headers.put("Idempotency-Key", requestId.toString());
		return send("POST", path, new Document("text", text).toJson(), headers);
	}

	private HttpResponse<String> send(String method, String path, String body, Map<String, String> headers) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
		headers.forEach(request::header);
		if (body != null) { request.header("Content-Type", "application/json"); }
		return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
	}

	private String cookie(HttpResponse<?> response, String name) {
		return response.headers().allValues("Set-Cookie").stream().flatMap(value -> HttpCookie.parse(value).stream())
				.filter(value -> value.getName().equals(name)).findFirst().orElseThrow().getValue();
	}
}

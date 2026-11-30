package com.gtog.event.infrastructure.in.web;

import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.gtog.UserTestFixtures;
import com.gtog.event.domain.model.EventType;
import com.gtog.event.domain.model.FixedDateSchedule;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.infrastructure.out.persistence.EventDocument;
import com.gtog.user.infrastructure.out.persistence.UserDocument;
import com.jayway.jsonpath.JsonPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.auth.auto-verify-email=false")
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class FixedDateCompatibilityIntegrationTest {
	private static final String REQUEST = """
			{"title":"Cena","startsAt":"2027-03-28T01:30:00","endsAt":"2027-03-28T04:30:00",
			"timeZone":"Europe/Madrid","modality":"IN_PERSON","publicInvitationEnabled":true,
			"venue":{"placeName":"Sala","address":"Dirección","latitude":0,"longitude":0,"placeId":"p"}}
			""";
	private final int port;
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final PasswordEncoder passwords;
	private final HttpClient client = HttpClient.newHttpClient();
	private Map<String, String> auth;
	@MockitoBean private Clock clock;

	FixedDateCompatibilityIntegrationTest(@Value("${local.server.port}") int port, MongoTemplate mongo,
			EventRepositoryPort events, PasswordEncoder passwords) {
		this.port = port; this.mongo = mongo; this.events = events; this.passwords = passwords;
	}

	@BeforeEach void setUp() throws Exception {
		when(clock.instant()).thenReturn(Instant.parse("2027-03-01T10:00:00Z"));
		mongo.remove(new Query(), EventDocument.class);
		mongo.remove(new Query(), UserDocument.class);
		mongo.getCollection("responses").deleteMany(new Document());
		mongo.insert(UserTestFixtures.verified("host", "Anfitrión", "host@example.com", passwords.encode("password12"), "UTC"));
		String csrf = cookie(send("GET", "/actuator/health", "", Map.of()), "XSRF-TOKEN");
		var login = send("POST", "/api/auth/login", "{\"email\":\"host@example.com\",\"password\":\"password12\"}",
				Map.of("Content-Type", "application/json", "Cookie", "XSRF-TOKEN=" + csrf, "X-XSRF-TOKEN", csrf));
		assertThat(login.statusCode()).isEqualTo(200);
		auth = Map.of("Content-Type", "application/json", "Cookie", "XSRF-TOKEN=" + csrf + "; JSESSIONID=" + cookie(login, "JSESSIONID"),
				"X-XSRF-TOKEN", csrf);
	}

	@AfterEach void close() { client.close(); }

	@Test void theExistingCreationRequestPersistsAnExplicitFixedDateTypeAndKeepsTheLocalFields() throws Exception {
		var created = send("POST", "/api/events", REQUEST, auth);
		assertThat(created.statusCode()).isEqualTo(201);
		var json = JsonPath.parse(created.body());
		String id = json.read("$.id");
		assertThat(created.headers().firstValue("Location")).contains("/api/events/" + id);
		assertThat(json.read("$.eventType", String.class)).isEqualTo("FIXED_DATE");
		assertThat(json.read("$.startsAt", String.class)).isEqualTo("2027-03-28T01:30:00");
		assertThat(json.read("$.endsAt", String.class)).isEqualTo("2027-03-28T04:30:00");
		assertThat(json.read("$.timeZone", String.class)).isEqualTo("Europe/Madrid");
		assertThat(bson(id).getString("eventType")).isEqualTo("FIXED_DATE");
		assertThat(bson(id).getLong("version")).isZero();
		assertThat(events.findById(id).orElseThrow().getSchedule()).isInstanceOf(FixedDateSchedule.class);
		var listing = send("GET", "/api/events", "", auth);
		assertThat(listing.statusCode()).isEqualTo(200);
		assertThat(JsonPath.parse(listing.body()).read("$[0].eventType", String.class)).isEqualTo("FIXED_DATE");
	}

	@Test void aDocumentWithoutTypeRemainsReadableEditablePublishableAndAnswerableWithoutAMigration() throws Exception {
		var created = send("POST", "/api/events", REQUEST, auth);
		assertThat(created.statusCode()).isEqualTo(201);
		String id = JsonPath.parse(created.body()).read("$.id");
		var startsAt = mongo.getConverter().convertToMongoType(LocalDateTime.parse("2027-03-28T01:30:00"));
		var endsAt = mongo.getConverter().convertToMongoType(LocalDateTime.parse("2027-03-28T04:30:00"));
		mongo.getCollection("events").updateOne(new Document("_id", id),
				new Document("$unset", new Document("eventType", "").append("fixedDates", ""))
						.append("$set", new Document("startsAt", startsAt).append("endsAt", endsAt)));
		Document legacy = bson(id);
		assertThat(legacy).doesNotContainKeys("eventType", "fixedDates").containsKeys("startsAt", "endsAt");
		assertThat(events.findById(id).orElseThrow().getEventType()).isEqualTo(EventType.FIXED_DATE);
		var detail = send("GET", "/api/events/" + id, "", auth);
		assertThat(detail.statusCode()).isEqualTo(200);
		assertThat(JsonPath.parse(detail.body()).read("$.eventType", String.class)).isEqualTo("FIXED_DATE");
		assertThat(send("GET", "/api/events", "", auth).statusCode()).isEqualTo(200);
		assertThat(bson(id)).isEqualTo(legacy);

		var edited = send("PUT", "/api/events/" + id, REQUEST.replace("Cena", "Cena editada"), auth);
		assertThat(edited.statusCode()).isEqualTo(200);
		assertThat(bson(id).getString("eventType")).isEqualTo("FIXED_DATE");
		assertThat(bson(id).getLong("version")).isEqualTo(legacy.getLong("version") + 1);
		var published = send("POST", "/api/events/" + id + "/publish", "", auth);
		assertThat(published.statusCode()).isEqualTo(200);
		String option = JsonPath.parse(published.body()).read("$.responseOptions[0].id");
		String joinToken = events.findById(id).orElseThrow().getPublicInvitation().token();
		var preview = send("GET", "/api/invitations/join/" + joinToken, "", Map.of());
		assertThat(preview.statusCode()).isEqualTo(200);
		assertThat(JsonPath.parse(preview.body()).read("$.eventType", String.class)).isEqualTo("FIXED_DATE");

		var guest = send("POST", "/api/events/" + id + "/guests", "{\"name\":\"Ana\",\"email\":\"ana@example.com\"}", auth);
		assertThat(guest.statusCode()).isEqualTo(201);
		String invitationPath = JsonPath.parse(guest.body()).read("$.invitationPath");
		String route = "/api/invitations/" + invitationPath.substring("/r/".length());
		var invitation = send("GET", route, "", Map.of());
		assertThat(invitation.statusCode()).isEqualTo(200);
		var view = JsonPath.parse(invitation.body());
		assertThat(view.read("$.eventType", String.class)).isEqualTo("FIXED_DATE");
		assertThat(view.read("$.startsAtInstant", String.class)).isEqualTo("2027-03-28T00:30:00Z");
		assertThat(view.read("$.endsAtInstant", String.class)).isEqualTo("2027-03-28T02:30:00Z");
		assertThat(view.read("$.canRespond", Boolean.class)).isTrue();
		var answer = send("PUT", route + "/response", "{\"responseOptionId\":\"" + option + "\"}", Map.of("Content-Type", "application/json"));
		assertThat(answer.statusCode()).isEqualTo(200);
		var dashboard = send("GET", "/api/events/" + id + "/dashboard", "", auth);
		assertThat(dashboard.statusCode()).isEqualTo(200);
		assertThat(JsonPath.parse(dashboard.body()).read("$.totals.attending", Integer.class)).isEqualTo(1);
		var calendar = send("GET", route + "/calendar", "", Map.of());
		assertThat(calendar.statusCode()).isEqualTo(200);
		assertThat(calendar.body()).contains("BEGIN:VCALENDAR", "Cena editada");
		assertThat(send("POST", "/api/events/" + id + "/cancel", "{}", auth).statusCode()).isEqualTo(200);
		assertThat(send("GET", route, "", Map.of()).statusCode()).isEqualTo(200);
		assertThat(send("GET", route + "/calendar", "", Map.of()).statusCode()).isEqualTo(409);
	}

	@Test void anUnsupportedStoredTypeIsNotSilentlyReinterpretedAsFixedDate() throws Exception {
		var created = send("POST", "/api/events", REQUEST, auth);
		assertThat(created.statusCode()).isEqualTo(201);
		String id = JsonPath.parse(created.body()).read("$.id");
		mongo.getCollection("events").updateOne(new Document("_id", id), new Document("$set", new Document("eventType", "UNKNOWN_TYPE")));
		var detail = send("GET", "/api/events/" + id, "", auth);
		assertThat(detail.statusCode()).isEqualTo(500);
		assertThat(detail.headers().firstValue("Content-Type")).contains("application/problem+json");
		assertThat(detail.body()).doesNotContain("UNKNOWN_TYPE", "IllegalArgumentException");
	}

	@Test void aDateOnlyAndPlainVenuePublishAndCloseResponsesAndJoiningAtTheSameLocalDayBoundary() throws Exception {
		var request = minimal();
		var created = send("POST", "/api/events", request.toJson(), auth);
		assertThat(created.statusCode()).isEqualTo(201);
		String id = JsonPath.parse(created.body()).read("$.id");
		String root = "/api/events/" + id;
		assertThat(bson(id)).doesNotContainKeys("startsAt", "endsAt");
		assertThat(bson(id).get("fixedDates", Document.class)).containsEntry("startDate", "2027-03-28")
				.doesNotContainKeys("startTime", "endDate", "endTime");
		assertThat(send("PUT", root, request.append("title", "Cena editada").toJson(), auth).statusCode()).isEqualTo(200);
		assertThat(send("PUT", root + "/venue", new Document("placeName","Sala nueva").append("address","Nueva dirección").toJson(), auth)
				.statusCode()).isEqualTo(200);
		var guest = send("POST", root + "/guests", new Document("name", "Ana").append("email", "ana@example.com").toJson(), auth);
		assertThat(guest.statusCode()).isEqualTo(201);
		String invitationPath = JsonPath.parse(guest.body()).read("$.invitationPath");
		String invitation = "/api/invitations/" + invitationPath.substring(3);
		var published = send("POST", root + "/publish", "", auth);
		assertThat(published.statusCode()).isEqualTo(200);
		String option = JsonPath.parse(published.body()).read("$.responseOptions[0].id");
		String join = "/api/invitations/join/" + events.findById(id).orElseThrow().getPublicInvitation().token();
		var publicView = JsonPath.parse(send("GET", invitation, "", Map.of()).body());
		assertThat(publicView.<String>read("$.startDate")).isEqualTo("2027-03-28");
		assertThat(publicView.<String>read("$.venue.placeName")).isEqualTo("Sala nueva");
		assertThat(publicView.<Map<String, Object>>read("$")).doesNotContainKeys("startTime", "endsAtInstant", "startsAtInstant");
		var calendar = send("GET", invitation + "/calendar", "", Map.of());
		assertThat(calendar.statusCode()).isEqualTo(200);
		assertThat(calendar.body()).contains("DTSTART;VALUE=DATE:20270328").doesNotContain("DTEND", "T000000");

		var headers = Map.of("Content-Type", "application/json");
		String answer = new Document("responseOptionId", option).toJson();
		Instant close = Instant.parse("2027-03-28T22:00:00Z");
		when(clock.instant()).thenReturn(close.minusNanos(1));
		assertThat(send("PUT", invitation + "/response", answer, headers).statusCode()).isEqualTo(200);
		assertThat(send("POST", join, new Document("name", "Invitada").toJson(), headers).statusCode()).isEqualTo(201);
		when(clock.instant()).thenReturn(close);
		assertThat(send("PUT", invitation + "/response", answer, headers).statusCode()).isEqualTo(409);
		var denied = send("POST", join, new Document("name", "Otra").toJson(), headers);
		assertThat(denied.statusCode()).isEqualTo(409);
		assertThat(JsonPath.parse(denied.body()).<String>read("$.code")).isEqualTo("JOIN_CLOSED");
		assertThat(bson(id).getString("status")).isEqualTo("PUBLISHED");
	}

	@Test void missingStartTimeRejectsHoursBeforeOnCreateEditDedicatedUpdateAndPublish() throws Exception {
		var online = minimal().append("modality","ONLINE");
		online.remove("venue");
		var access = new Document("platform","Zoom").append("url","https://meeting.example.com")
				.append("linkVisibility","HOURS_BEFORE").append("hoursBefore",2);
		online.put("onlineAccess",access);
		assertThat(send("POST", "/api/events", online.toJson(), auth).statusCode()).isEqualTo(422);
		online.put("startTime","00:00:00");
		var created = send("POST", "/api/events", online.toJson(), auth);
		assertThat(created.statusCode()).isEqualTo(201);
		assertThat(JsonPath.parse(created.body()).<String>read("$.startsAt")).isEqualTo("2027-03-28T00:00:00");
		String id = JsonPath.parse(created.body()).read("$.id");
		online.remove("startTime");
		online.remove("onlineAccess");
		assertThat(send("PUT", "/api/events/" + id, online.toJson(), auth).statusCode()).isEqualTo(422);
		online.put("onlineAccess", new Document(access).append("linkVisibility","ALWAYS").append("hoursBefore",null));
		assertThat(send("PUT", "/api/events/" + id, online.toJson(), auth).statusCode()).isEqualTo(200);
		assertThat(send("PUT", "/api/events/" + id + "/online-access", access.toJson(), auth).statusCode()).isEqualTo(422);
		mongo.getCollection("events").updateOne(new Document("_id",id),
				new Document("$set",new Document("onlineAccess.linkVisibility","HOURS_BEFORE").append("onlineAccess.hoursBefore",2)));
		assertThat(send("POST", "/api/events/" + id + "/publish", "", auth).statusCode()).isEqualTo(422);
	}

	@Test void rejectsMixedTemporalFormatsOutOfRangeCoordinatesAndVenueInOnlineEdits() throws Exception {
		assertThat(send("POST", "/api/events", minimal().append("startsAt","2027-03-28T09:00:00").toJson(), auth)
				.statusCode()).isEqualTo(422);
		var invalid = minimal();
		invalid.get("venue",Document.class).append("latitude",91).append("longitude",0);
		assertThat(send("POST", "/api/events", invalid.toJson(), auth).statusCode()).isEqualTo(422);
		var created = send("POST", "/api/events", minimal().toJson(), auth);
		assertThat(created.statusCode()).isEqualTo(201);
		String id = JsonPath.parse(created.body()).read("$.id");
		var online = minimal().append("modality","ONLINE").append("onlineAccess",
				new Document("platform","Zoom").append("url","https://meeting.example.com").append("linkVisibility","ALWAYS"));
		assertThat(send("PUT", "/api/events/" + id, online.toJson(), auth).statusCode()).isEqualTo(409);
	}

	private Document minimal() {
		var data = Document.parse(REQUEST);
		data.remove("startsAt");
		data.remove("endsAt");
		return data.append("startDate","2027-03-28")
				.append("venue",new Document("placeName","Sala").append("address","Calle Mayor"));
	}

	private Document bson(String id) {
		return mongo.getCollection("events").find(new Document("_id", id)).first();
	}

	private HttpResponse<String> send(String method, String path, String body, Map<String, String> headers) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
		headers.forEach(request::header);
		return client.send(request.method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private String cookie(HttpResponse<?> response, String name) {
		return response.headers().allValues("Set-Cookie").stream().flatMap(value -> HttpCookie.parse(value).stream())
				.filter(value -> value.getName().equals(name)).findFirst().orElseThrow().getValue();
	}
}

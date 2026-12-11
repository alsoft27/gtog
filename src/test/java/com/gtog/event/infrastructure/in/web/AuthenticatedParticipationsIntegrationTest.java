package com.gtog.event.infrastructure.in.web;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.gtog.UserTestFixtures;
import com.gtog.event.DatePollTestFixtures;
import com.gtog.event.InvitationTestFixtures;
import com.gtog.event.GuestTestFixtures;
import com.gtog.event.domain.model.DatePollSchedule;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.GuestAvailability;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.model.InvitationStatus;
import com.gtog.event.domain.model.LinkVisibility;
import com.gtog.event.domain.port.out.EventGuestRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort.Key;
import com.gtog.event.domain.port.out.HostNamesPort;
import com.gtog.user.domain.model.AuthToken;
import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "local"})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AuthenticatedParticipationsIntegrationTest {
	private static final String ROOT = "/api/participations";
	private static final String OWN = ROOT + "/fixed";
	private static final String ALICE = "alice";
	private static final String BOB = "bob";
	private static final String HOST = "host-1";
	private final MockMvc mvc;
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final EventGuestRepositoryPort guests;
	private final UserRepositoryPort users;
	@MockitoBean private Clock clock;
	@MockitoSpyBean private GuestResponseRepositoryPort responses;
	@MockitoSpyBean private HostNamesPort hostNames;

	AuthenticatedParticipationsIntegrationTest(MockMvc mvc, MongoTemplate mongo, EventRepositoryPort events,
			EventGuestRepositoryPort guests, UserRepositoryPort users) {
		this.mvc = mvc;
		this.mongo = mongo;
		this.events = events;
		this.guests = guests;
		this.users = users;
	}

	@BeforeEach
	void setUp() {
		for (String collection : List.of("events", "users", "responses", "event_comments", "auth_tokens")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		when(clock.instant()).thenReturn(NOW);
		for (String id : List.of(ALICE, BOB, HOST)) {
			mongo.insert(UserTestFixtures.verified(id, "Cuenta " + id, email(id), "unused-test-hash", "UTC"));
		}
	}

	@Test
	void listsOnlyOwnLinkedAnswersInBatchesAndKeepsHistoricHostNullable() throws Exception {
		var fixed = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11, 12);
		var poll = poll(21, 22);
		link(fixed, 0, ALICE);
		link(fixed, 1, BOB);
		link(poll, 0, ALICE);
		link(poll, 1, BOB);
		var closed = fixed("closed", HOST, EventStatus.PUBLISHED, false, 31);
		link(closed, 0, ALICE);
		setStatus(closed, EventStatus.CANCELLED);
		fixed("organized", ALICE, EventStatus.PUBLISHED, true, 41);
		var draft = fixed("draft", HOST, EventStatus.PUBLISHED, true, 51);
		link(draft, 0, ALICE);
		setStatus(draft, EventStatus.DRAFT);
		responses.insert(new GuestResponse(fixed.getId(), guestToken(fixed, 0), List.of("no-id"), NOW, NOW));
		responses.insert(new GuestResponse(fixed.getId(), guestToken(fixed, 1), List.of("yes-id"), NOW, NOW));
		saveVote(poll, 0, List.of());
		saveVote(poll, 1, List.of(candidate(poll)));
		clearInvocations(responses, hostNames);

		var result = as(get(ROOT), ALICE).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.length()").value(3)).andReturn();
		var body = result.getResponse().getContentAsString();
		var data = JsonPath.parse(body);
		assertThat(data.<List<String>>read("$[?(@.eventId == 'fixed')].myResponse.responseOptionIds[0]")).containsExactly("no-id");
		assertThat(data.<List<String>>read("$[?(@.eventId == 'fixed')].hostName")).containsExactly("Cuenta host-1");
		assertThat(data.<List<String>>read("$[?(@.eventId == 'fixed')].responseStatus")).containsExactly("ANSWERED");
		assertThat(data.<List<Boolean>>read("$[?(@.eventId == 'closed')].canRespond")).containsExactly(false);
		var polls = data.<List<java.util.Map<String, Object>>>read("$[?(@.eventType == 'DATE_POLL')]");
		assertThat(polls.getFirst()).containsEntry("hostName", null).containsEntry("responseStatus", "ANSWERED");
		assertThat(((java.util.Map<?, ?>) polls.getFirst().get("myAvailability")).get("candidateDateIds")).isEqualTo(List.of());
		assertThat(body).doesNotContain(InvitationTestFixtures.PASSWORD,
				guestToken(fixed, 0), guestToken(fixed, 1), "guest12@example.com", "pollResults", "hostId", email(BOB), "organized", "draft");
		verify(responses).findOwnAnswers(java.util.Set.of(new Key("fixed", guestToken(fixed, 0)),
				new Key(poll.getId(), guestToken(poll, 0)), new Key("closed", guestToken(closed, 0))));
		verify(hostNames).findNames(java.util.Set.of(HOST, "host-id"));
		assertThat(mongo.getCollection("events").listIndexes())
				.anyMatch(index -> "event_participant_user".equals(index.getString("name"))
						&& index.get("key", Document.class).containsKey("guests.userId")
						&& !Boolean.TRUE.equals(index.getBoolean("unique")));
		verifyNoMoreInteractions(responses, hostNames);
		as(get(ROOT), HOST).andExpect(content().json("[]"));
	}

	@Test
	void activationMakesEarlierLinksVisibleWithoutMovingThem() throws Exception {
		var pending = User.pendingRegistration("Pendiente", "pending@example.com");
		users.insertPendingIfAbsent(pending);
		var event = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11);
		assertThat(guests.bindGuestAccount("fixed", guestToken(event, 0),
				new GuestAccountLink(pending.getId(), pending.getEmail()))).isTrue();
		var token = "A".repeat(43);
		assertThat(users.storeVerificationToken(pending.getId(), AuthToken.hash(token), NOW.plusSeconds(600))).isTrue();
		var credentials = new Document("email", pending.getEmail()).append("password", "password12").toJson();
		mvc.perform(json(post("/api/auth/login").with(csrf()), credentials)).andExpect(status().isUnauthorized());
		mvc.perform(json(post("/api/auth/verify-email").with(csrf()), new Document("token", token).append("name", "Activada")
				.append("timeZone", "UTC").append("newPassword", "password12").toJson())).andExpect(status().isOk());
		var session = (MockHttpSession) mvc.perform(json(post("/api/auth/login").with(csrf()), credentials))
				.andExpect(status().isOk()).andReturn().getRequest().getSession(false);
		mvc.perform(get(ROOT).session(session)).andExpect(status().isOk()).andExpect(jsonPath("$[0].eventId").value("fixed"));
		assertThat(events.findById("fixed").orElseThrow().getGuests().getFirst().getAccountLink().userId()).isEqualTo(pending.getId());
	}

	@Test
	void preservesVisibilityAndInvitationOpeningRulesInDetailResponseAndCalendar() throws Exception {
		var event = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11, 12);
		link(event, 0, ALICE);
		as(get(OWN), ALICE).andExpect(status().isOk())
				.andExpect(jsonPath("$.invitation.onlineAccess").doesNotExist()).andExpect(jsonPath("$.canDownloadCalendar").value(true));
		as(get(OWN + "/calendar"), ALICE).andExpect(status().isOk()).andExpect(content().string(containsString("BEGIN:VCALENDAR")))
				.andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain(InvitationTestFixtures.URL));
		as(json(put(OWN + "/response").with(csrf()), """
				{"scheduleVersion":0,"responseOptionIds":["yes-id","no-id"],"userId":"bob","guestId":"guest-12","email":"bob@example.com"}
				"""), ALICE).andExpect(status().isOk()).andExpect(jsonPath("$.invitation.onlineAccess.url").value(InvitationTestFixtures.URL))
				.andExpect(jsonPath("$.invitation.myResponse.responseOptionIds.length()").value(2));
		assertThat(responses.find("fixed", guestToken(event, 1))).isEmpty();
		as(get(OWN + "/calendar"), ALICE).andExpect(content().string(containsString(InvitationTestFixtures.URL)));
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "no-id")), ALICE)
				.andExpect(jsonPath("$.invitation.onlineAccess").doesNotExist());
		assertThat(events.findById("fixed").orElseThrow().getGuests()).hasSize(2)
				.allMatch(guest -> guest.getInvitationStatus() == InvitationStatus.NOT_SENT);
	}

	@Test
	void reprogrammedFixedDateAndNewPollRoundRequireFreshResponses() throws Exception {
		var fixed = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11);
		var poll = poll(21);
		link(fixed, 0, ALICE);
		link(poll, 0, ALICE);
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "yes-id")), ALICE).andExpect(status().isOk());
		as(json(put("/api/events/fixed").with(csrf()), """
				{"title":"Cena","description":"Cambio de fecha","startDate":"2027-01-02","startTime":"18:00",
				"endDate":"2027-01-02","endTime":"20:00","timeZone":"Europe/Madrid","modality":"ONLINE",
				"allowResponseChange":true,"confirmResponseReset":true}
				"""), HOST).andExpect(status().isOk());
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "yes-id")), ALICE)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_SCHEDULE"));
		var list = as(get(ROOT), ALICE).andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.parse(list).<List<String>>read("$[?(@.eventId == 'fixed')].responseStatus")).containsExactly("PENDING");
		as(get(OWN), ALICE).andExpect(jsonPath("$.invitation.scheduleVersion").value(1))
				.andExpect(jsonPath("$.invitation.canRespond").value(true)).andExpect(jsonPath("$.invitation.myResponse").doesNotExist());
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(1, "yes-id")), ALICE).andExpect(status().isOk());

		var pollPath = ROOT + "/" + poll.getId();
		as(json(put(pollPath + "/response").with(csrf()), "{\"pollRevision\":0,\"candidateDateIds\":[]}"), ALICE).andExpect(status().isOk());
		update(poll, "datePoll.pollRevision", 1L);
		as(get(pollPath), ALICE).andExpect(jsonPath("$.invitation.myAvailability").doesNotExist())
				.andExpect(jsonPath("$.invitation.canRespond").value(true)).andExpect(jsonPath("$.canDownloadCalendar").value(false));
		as(json(put(pollPath + "/response").with(csrf()), "{\"pollRevision\":0,\"candidateDateIds\":[]}"), ALICE)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_POLL_REVISION"));
		as(get(pollPath + "/calendar"), ALICE).andExpect(status().isConflict());
		as(json(put(pollPath + "/response").with(csrf()), "{\"pollRevision\":1,\"candidateDateIds\":[]}"), ALICE)
				.andExpect(status().isOk()).andExpect(jsonPath("$.invitation.myAvailability.candidateDateIds").isEmpty());
	}

	@Test
	void pollDetailMatchesIndividualVoteVisibilityAndTheListOmitsVotes() throws Exception {
		var poll = poll(21, 22);
		link(poll, 0, ALICE);
		link(poll, 1, BOB);
		saveVote(poll, 0, List.of());
		saveVote(poll, 1, List.of(candidate(poll)));
		var path = ROOT + "/" + poll.getId();
		when(clock.instant()).thenReturn(Instant.parse("2027-05-09T16:00:00Z"));
		as(get(path), ALICE).andExpect(jsonPath("$.invitation.pollResults").doesNotExist());
		when(clock.instant()).thenReturn(Instant.parse("2027-05-09T16:00:01Z"));
		var detail = as(get(path), ALICE).andExpect(jsonPath("$.invitation.pollResults.votes.length()").value(2))
				.andReturn().getResponse().getContentAsString();
		assertThat(events.findById(poll.getId()).orElseThrow().getGuests().getFirst().getInvitationStatus())
				.isEqualTo(InvitationStatus.NOT_SENT);
		var linkView = as(get(invitation(poll, 0)), ALICE).andReturn().getResponse().getContentAsString();
		assertThat(JsonPath.parse(detail).<Object>read("$.invitation.pollResults"))
				.isEqualTo(JsonPath.parse(linkView).<Object>read("$.pollResults"));
		as(get(ROOT), ALICE).andExpect(jsonPath("$[0].pollResults").doesNotExist());
	}

	@Test
	void enforcesSessionCsrfAndIndistinguishableNotFoundAfterRemoval() throws Exception {
		var own = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11);
		var draft = fixed("draft", HOST, EventStatus.PUBLISHED, true, 21);
		link(own, 0, ALICE);
		link(draft, 0, ALICE);
		setStatus(draft, EventStatus.DRAFT);
		mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
		mvc.perform(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "yes-id"))).andExpect(status().isUnauthorized());
		as(json(put(OWN + "/response"), fixedAnswer(0, "yes-id")), ALICE).andExpect(status().isForbidden());
		as(comment(OWN, UUID.randomUUID()), ALICE).andExpect(status().isForbidden());
		as(delete(OWN + "/comments/unknown"), ALICE).andExpect(status().isForbidden());
		String missing = notFound(ROOT + "/missing", ALICE);
		assertThat(notFound(OWN, BOB)).isEqualTo(missing);
		assertThat(notFound(ROOT + "/draft", ALICE)).isEqualTo(missing);
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "yes-id")), BOB).andExpect(status().isNotFound());
		assertThat(notFound(OWN + "/calendar", BOB)).isEqualTo(missing);
		assertThat(notFound(OWN + "/comments", BOB)).isEqualTo(missing);
		as(delete("/api/events/fixed/guests/" + own.getGuests().getFirst().getId()).with(csrf()), HOST)
				.andExpect(status().isNoContent());
		assertThat(notFound(OWN, ALICE)).isEqualTo(missing);
		assertThat(notFound(OWN + "/comments", ALICE)).isEqualTo(missing);
		assertThat(notFound(OWN + "/calendar", ALICE)).isEqualTo(missing);
		as(json(put(OWN + "/response").with(csrf()), fixedAnswer(0, "yes-id")), ALICE).andExpect(status().isNotFound());
		as(comment(OWN, UUID.randomUUID()).with(csrf()), ALICE).andExpect(status().isNotFound());
		as(delete(OWN + "/comments/unknown").with(csrf()), ALICE).andExpect(status().isNotFound());
		as(get(ROOT), ALICE).andExpect(content().json("[]"));
	}

	@Test
	void wallSharesAuthorshipIdempotencyLimitsAndLifecycleBetweenRoutes() throws Exception {
		var event = fixed("fixed", HOST, EventStatus.PUBLISHED, true, 11, 12);
		link(event, 0, ALICE);
		link(event, 1, BOB);
		var key = UUID.randomUUID();
		var old = as(comment(invitation(event, 0), key).with(csrf()), ALICE).andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String id = JsonPath.parse(old).read("$.id");
		as(comment(OWN, key).with(csrf()), ALICE).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
		as(comment(OWN, UUID.randomUUID()).with(csrf()), ALICE).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("COMMENT_RATE_LIMIT")).andExpect(header().exists("Retry-After"));
		as(delete(OWN + "/comments/" + id).with(csrf()), BOB).andExpect(status().isNotFound());
		when(clock.instant()).thenReturn(NOW.plusSeconds(10));
		as(comment(OWN, UUID.randomUUID()).with(csrf()), BOB).andExpect(status().isCreated());
		var firstPage = as(get(OWN + "/comments?limit=1"), ALICE).andExpect(jsonPath("$.items[0].canDelete").value(false))
				.andReturn().getResponse().getContentAsString();
		String cursor = JsonPath.parse(firstPage).read("$.nextCursor");
		as(get(OWN + "/comments").param("limit", "1").param("cursor", cursor), ALICE)
				.andExpect(jsonPath("$.items[0].id").value(id))
				.andExpect(jsonPath("$.items[0].canDelete").value(true));
		setStatus(event, EventStatus.FINISHED);
		as(get(OWN + "/comments"), ALICE).andExpect(jsonPath("$.canPost").value(true));
		as(get(OWN), ALICE).andExpect(jsonPath("$.invitation.canRespond").value(false));
		as(delete(OWN + "/comments/" + id).with(csrf()), ALICE).andExpect(status().isNoContent());
		when(clock.instant()).thenReturn(NOW.plusSeconds(20));
		as(comment(OWN, UUID.randomUUID()).with(csrf()), ALICE).andExpect(status().isCreated())
				.andExpect(header().string("Location", containsString(OWN + "/comments/")));
		setStatus(event, EventStatus.CANCELLED);
		as(get(OWN + "/comments"), ALICE).andExpect(jsonPath("$.canPost").value(false));
		as(comment(OWN, UUID.randomUUID()).with(csrf()), ALICE).andExpect(status().isConflict());
		as(get(OWN + "/calendar"), ALICE).andExpect(status().isConflict());
	}

	@Test
	void generatedOpenApiContainsAllParticipationOperationsAndSecuritySchemes() throws Exception {
		mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
				.andExpect(jsonPath("$.components.securitySchemes.session.name").value("JSESSIONID"))
				.andExpect(jsonPath("$.paths['/api/participations'].get.responses['200']").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}'].get.responses['404']").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}/response'].put.responses['409']").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}/response'].put.security[0].csrfHeader").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}/calendar'].get.responses['200'].content['text/calendar']").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}/comments'].post.responses['429']").exists())
				.andExpect(jsonPath("$.paths['/api/participations/{eventId}/comments/{commentId}'].delete.responses['204']").exists());
	}

	private Event fixed(String id, String host, EventStatus status, boolean changes, int... guestIds) {
		var template = InvitationTestFixtures.event(status, LinkVisibility.ON_CONFIRMATION);
		var participants = java.util.Arrays.stream(guestIds)
				.mapToObj(GuestTestFixtures::guest).toList();
		return events.insert(Event.reconstituteBuilder().id(id).hostId(host).title("Cena").description(template.getDescription())
				.startsAt(template.getStartsAt()).endsAt(template.getEndsAt()).timeZone(template.getTimeZone())
				.modality(template.getModality()).onlineAccess(template.getOnlineAccess()).status(status)
				.responseOptions(template.getResponseOptions()).allowResponseChange(changes).guests(participants)
				.cancelledAt(template.getCancelledAt()).cancellationReason(template.getCancellationReason()).build());
	}

	private Event poll(int... guestIds) {
		var event = DatePollTestFixtures.draft(null);
		for (int id : guestIds) { event.addGuest(GuestTestFixtures.guest(id)); }
		event.publish();
		return events.insert(event);
	}

	private void link(Event event, int index, String account) {
		assertThat(guests.bindGuestAccount(event.getId(), guestToken(event, index), new GuestAccountLink(account, email(account)))).isTrue();
	}

	private String candidate(Event poll) { return ((DatePollSchedule) poll.getSchedule()).candidateDates().getFirst().id(); }
	private void saveVote(Event poll, int index, List<String> votes) {
		responses.saveAvailability(poll.getId(), guestToken(poll, index), new GuestAvailability(0, votes, NOW, NOW), true);
	}
	private void setStatus(Event event, EventStatus status) { update(event, "status", status.name()); }
	private void update(Event event, String field, Object value) {
		mongo.updateFirst(org.springframework.data.mongodb.core.query.Query.query(
				org.springframework.data.mongodb.core.query.Criteria.where("id").is(event.getId())),
				new org.springframework.data.mongodb.core.query.Update().set(field, value),
				com.gtog.event.infrastructure.out.persistence.EventDocument.class);
	}
	private String notFound(String path, String id) throws Exception {
		return as(get(path), id).andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.instance").value(ROOT)).andReturn().getResponse().getContentAsString();
	}
	private static MockHttpServletRequestBuilder comment(String path, UUID key) {
		return json(post(path + "/comments").header("Idempotency-Key", key), "{\"text\":\"Comentario\"}");
	}
	private static String fixedAnswer(long version, String option) {
		return new Document("scheduleVersion", version).append("responseOptionIds", List.of(option)).toJson();
	}
	private static String email(String account) { return account + "@example.com"; }
	private static String guestToken(Event event, int index) { return event.getGuests().get(index).getToken(); }
	private static String invitation(Event event, int index) { return "/api/invitations/" + guestToken(event, index); }
	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String content) {
		return request.contentType("application/json").content(content);
	}
	private ResultActions as(MockHttpServletRequestBuilder request, String id) throws Exception {
		return mvc.perform(request.with(user(new AuthenticatedUser(id, "Cuenta " + id, email(id), "unused-test-hash", "UTC", true))));
	}
}

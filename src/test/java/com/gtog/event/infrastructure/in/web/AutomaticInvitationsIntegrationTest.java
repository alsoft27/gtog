package com.gtog.event.infrastructure.in.web;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.gtog.UserTestFixtures;
import com.gtog.event.application.SendInvitationsService;
import com.gtog.event.domain.model.*;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.port.out.AutomaticInvitationQueuePort;
import com.gtog.event.domain.port.out.EventGuestRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.infrastructure.out.mail.CapturingEmailSenderAdapter;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;
import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.gtog.event.GuestTestFixtures.*;
import static com.gtog.event.InvitationTestFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.invitations.automatic.queue-capacity=1")
@ActiveProfiles({"test", "local", "automatic-invitations-test"})
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AutomaticInvitationsIntegrationTest {
	private static final String HOST = "host-1";
	private static final String EVENT = "event";
	private static final String PATH = "/api/events/" + EVENT;
	private final MockMvc mvc;
	private final MongoTemplate mongo;
	private final com.gtog.shared.operational.OperationalControlEngine operational;
	@MockitoSpyBean private AutomaticInvitationQueuePort queue;
	private final GuestResponseRepositoryPort responses;
	private final LinkedBlockingQueue<AutomaticInvitationJob> completed = new LinkedBlockingQueue<>();
	@MockitoBean private Clock clock;
	@MockitoSpyBean private EventRepositoryPort events;
	@MockitoSpyBean private EventGuestRepositoryPort guests;
	@MockitoSpyBean private CapturingEmailSenderAdapter mail;
	@MockitoSpyBean private SendInvitationsService sending;

	AutomaticInvitationsIntegrationTest(MockMvc mvc, MongoTemplate mongo, GuestResponseRepositoryPort responses,
			com.gtog.shared.operational.OperationalControlEngine operational) {
		this.mvc = mvc;
		this.mongo = mongo;
		this.responses = responses;
		this.operational = operational;
	}

	@BeforeEach
	void setUp() {
		for (String collection : List.of("events", "users", "responses", "event_comments", "auth_tokens")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		mongo.insert(UserTestFixtures.verified(HOST, "Anfitrión", "host@example.com", "unused-test-hash", "UTC"));
		mail.reset();
		when(clock.instant()).thenReturn(NOW);
		doAnswer(invocation -> {
			try { return invocation.callRealMethod(); }
			finally { completed.add(invocation.getArgument(0)); }
		}).when(sending).sendAutomatically(any(), any());
	}

	@ParameterizedTest
	@EnumSource(EventType.class)
	void publishesAndSendsOnlyToGuestsWithEmail(EventType type) throws Exception {
		var phoneOnly = Guest.create("Solo teléfono", null, "+34612345678", token(102), phone -> phone);
		if (type == EventType.FIXED_DATE) {
			events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101), phoneOnly));
		} else {
			var dates = List.of(new CandidateDate("first", LocalDate.of(2027, 1, 3), null),
					new CandidateDate("second", LocalDate.of(2027, 1, 4), null));
			events.insert(Event.reconstituteBuilder().id(EVENT).hostId(HOST).title("Consulta")
					.schedule(new DatePollSchedule(dates, "UTC")).responseDeadline(LocalDateTime.of(2027, 1, 2, 12, 0))
					.modality(Modality.IN_PERSON).status(EventStatus.DRAFT)
					.venue(new Venue("Sala", "Dirección", 0.0, 0.0, "place", null))
					.responseOptions(List.of()).guests(List.of(guest(101), phoneOnly)).build());
		}
		publish().andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
		awaitJob(EVENT);
		publish().andExpect(status().isConflict());
		assertRecipients("guest101@example.com");
		verify(queue, times(1)).submit(any());
	}

	@Test
	void publishesAnEmptyEventWithoutSchedulingAndDoesNotSendOnEdit() throws Exception {
		events.insert(event(EVENT, EventStatus.DRAFT, null));
		publish().andExpect(status().isOk());
		execute(put(PATH + "/venue"), """
				{"placeName":"Otra sala","address":"Calle nueva","latitude":0,"longitude":0,"placeId":"place"}
				""").andExpect(status().isOk());
		verify(queue, never()).submit(any());
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void schedulesOnlyNewGuestsAfterConfirmedIndividualAndBatchWrites() throws Exception {
		events.insert(event(EVENT, EventStatus.DRAFT, null));
		add("draft@example.com").andExpect(status().isCreated());
		assertThat(mail.attempts()).isEmpty();
		publish().andExpect(status().isOk());
		awaitJob(EVENT);
		add("individual@example.com").andExpect(status().isCreated());
		awaitJob(EVENT);
		execute(post(PATH + "/guests/batch"), """
				{"guests":[{"name":"Con correo","email":"batch@example.com"},{"name":"Solo teléfono","phone":"+34612345678"}]}
				""").andExpect(status().isCreated());
		awaitJob(EVENT);
		execute(post(PATH + "/guests/batch"), """
				{"guests":[{"name":"Nueva","email":"rejected@example.com"},{"name":"Duplicada","email":"batch@example.com"}]}
				""").andExpect(status().isConflict());
		assertRecipients("draft@example.com", "individual@example.com", "batch@example.com");
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(4);
		verify(queue, times(3)).submit(any());
	}

	@ParameterizedTest
	@CsvSource({"true,false", "false,false", "true,true", "false,true"})
	void coordinatesBothOrdersBetweenPublishAndAddingGuests(boolean publishFirst, boolean batch) throws Exception {
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101)));
		var gate = new Gate();
		try (var worker = Executors.newSingleThreadExecutor()) {
			if (publishFirst) {
				var delayed = doAnswer(call -> { gate.pause(); return call.callRealMethod(); }).when(guests);
				if (batch) { delayed.addGuests(eq(EVENT), eq(HOST), any()); }
				else { delayed.addGuest(eq(EVENT), eq(HOST), any(), any()); }
				var adding = worker.submit(() -> addNewGuest(batch).andReturn().getResponse().getStatus());
				try {
					gate.arrived();
					publish().andExpect(status().isOk());
					awaitJob(EVENT);
				} finally { gate.release(); }
				assertThat(adding.get(15, TimeUnit.SECONDS)).isEqualTo(201);
				awaitJob(EVENT);
			} else {
				doAnswer(call -> { gate.pause(); return call.callRealMethod(); }).when(events).updateExisting(any());
				var publishing = worker.submit(() -> publish().andReturn().getResponse().getStatus());
				try { gate.arrived(); addNewGuest(batch).andExpect(status().isCreated()); } finally { gate.release(); }
				assertThat(publishing.get(15, TimeUnit.SECONDS)).isEqualTo(409);
				publish().andExpect(status().isOk());
				awaitJob(EVENT);
			}
		}
		assertRecipients("guest101@example.com", "new@example.com");
	}

	@Test
	void doesNotEnqueueAnUnconfirmedPublicationEvenIfTheWriteWasApplied() throws Exception {
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101)));
		doAnswer(call -> {
			call.callRealMethod();
			throw new EventStorageException();
		}).when(events).updateExisting(any());
		publish().andExpect(status().isInternalServerError());
		assertThat(events.findById(EVENT).orElseThrow().getStatus()).isEqualTo(EventStatus.PUBLISHED);
		verify(queue, never()).submit(any());
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void doesNotEnqueueAnUnconfirmedAdditionEvenIfTheWriteWasApplied() throws Exception {
		events.insert(event(EVENT, EventStatus.PUBLISHED, null));
		doAnswer(call -> {
			call.callRealMethod();
			throw new EventStorageException();
		}).when(guests).addGuest(eq(EVENT), eq(HOST), any(), any());
		add("uncertain@example.com").andExpect(status().isInternalServerError());
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(1);
		verify(queue, never()).submit(any());
		assertThat(mail.attempts()).isEmpty();
	}

	@Test
	void suspendingMailSkipsQueuedWorkWithoutUndoingTheGuestAddition() throws Exception {
		var outbound = com.gtog.shared.operational.Operation.OUTBOUND_EMAIL;
		var gate = blockDelivery("guest101@example.com");
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101)));
		try {
			try {
				publish().andExpect(status().isOk());
				gate.arrived();
				add("queued@example.com").andExpect(status().isCreated());
				operational.update(java.util.Map.of(outbound, com.gtog.shared.operational.OperationalPolicy.switchOnly(false)));
			} finally { gate.release(); }
			awaitJob(EVENT);
			awaitJob(EVENT);
			assertRecipients("guest101@example.com");
			var queued = events.findById(EVENT).orElseThrow().getGuests().getLast();
			assertThat(queued.getEmailSendCount()).isZero();
			operational.update(java.util.Map.of(outbound, outbound.defaultPolicy()));
			manual(queued.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.results[0].status").value("SENT"));
			assertRecipients("guest101@example.com", "queued@example.com");
		} finally {
			operational.update(java.util.Map.of(outbound, outbound.defaultPolicy()));
		}
	}

	@Test
	void saturationDoesNotBlockHttpOrRunSmtpThereAndAuthStillWorks() throws Exception {
		var gate = blockDelivery("guest101@example.com");
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101)));
		try {
			publish().andExpect(status().isOk());
			gate.arrived();
			add("queued@example.com").andExpect(status().isCreated());
			add("rejected@example.com").andExpect(status().isCreated());
			mvc.perform(post("/api/auth/register").with(csrf())
					.contentType("application/json").content("{\"name\":\"Cuenta nueva\",\"email\":\"auth@example.com\"}"))
					.andExpect(status().isAccepted());
			assertThat(mongo.getCollection("users").countDocuments(new Document("email", "auth@example.com"))).isEqualTo(1);
			assertRecipients("auth@example.com");
		} finally { gate.release(); }
		awaitJob(EVENT);
		awaitJob(EVENT);
		assertRecipients("auth@example.com", "guest101@example.com", "queued@example.com");
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(3);
		String missed = events.findById(EVENT).orElseThrow().getGuests().getLast().getId();
		manual(missed).andExpect(status().isOk()).andExpect(jsonPath("$.results[0].status").value("SENT"));
		assertRecipients("auth@example.com", "guest101@example.com", "queued@example.com", "rejected@example.com");
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void sharesTheReservationWithManualSendingInBothOrders(boolean automaticFirst) throws Exception {
		var guest = guest(101);
		events.insert(event(EVENT, EventStatus.PUBLISHED, null, guest));
		var gate = blockDelivery(guest.getEmail());
		var job = new AutomaticInvitationJob(HOST, EVENT, List.of(new AutomaticInvitationJob.Recipient(guest.getId(), guest.getEmail())));
		try (var worker = Executors.newSingleThreadExecutor()) {
			if (automaticFirst) {
				queue.submit(job);
				try {
					gate.arrived();
					manual(guest.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.results[0].reason").value("THROTTLED"));
				} finally { gate.release(); }
				awaitJob(EVENT);
			} else {
				var manual = worker.submit(() -> manual(guest.getId()).andReturn().getResponse().getStatus());
				try { gate.arrived(); queue.submit(job); awaitJob(EVENT); }
				finally { gate.release(); }
				assertThat(manual.get(15, TimeUnit.SECONDS)).isEqualTo(200);
			}
		}
		assertRecipients(guest.getEmail());
		when(clock.instant()).thenReturn(NOW.plusSeconds(3601));
		queue.submit(job);
		awaitJob(EVENT);
		assertRecipients(guest.getEmail());
		manual(guest.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.results[0].status").value("SENT"));
		assertRecipients(guest.getEmail(), guest.getEmail());
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void stopsRemainingInvitationsAfterCancellationOrDeletion(boolean deleteEvent) throws Exception {
		var gate = blockDelivery("guest101@example.com");
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101), guest(102)));
		try {
			publish().andExpect(status().isOk());
			gate.arrived();
			if (deleteEvent) { execute(delete(PATH), null).andExpect(status().isNoContent()); }
			else { execute(post(PATH + "/cancel"), null).andExpect(status().isOk()); }
		} finally { gate.release(); }
		awaitJob(EVENT);
		assertRecipients("guest101@example.com");
		if (deleteEvent) { assertThat(events.findById(EVENT)).isEmpty(); }
		else { assertThat(events.findById(EVENT).orElseThrow().getStatus()).isEqualTo(EventStatus.CANCELLED); }
	}

	@Test
	void skipsAChangedContactAndAGuestWhoAnsweredWhileTheJobWasRunning() throws Exception {
		var gate = blockDelivery("guest101@example.com");
		var changed = guest(102);
		var answered = guest(103);
		var draft = events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101), changed, answered, guest(104)));
		try {
			publish().andExpect(status().isOk());
			gate.arrived();
			execute(put(PATH + "/guests/" + changed.getId()), """
					{"name":"Nuevo contacto","email":"changed@example.com"}
					""").andExpect(status().isOk());
			responses.insert(new GuestResponse(EVENT, answered.getToken(),
					List.of(draft.getResponseOptions().getFirst().id()), NOW, NOW));
		} finally { gate.release(); }
		awaitJob(EVENT);
		assertRecipients("guest101@example.com", "guest104@example.com");
	}

	@Test
	void honorsTheGlobalQuotaWithoutApplyingTheManualHttpBatchSize() throws Exception {
		var targets = IntStream.rangeClosed(101, 125).mapToObj(index -> guest(index)).toArray(Guest[]::new);
		events.insert(event(EVENT, EventStatus.DRAFT, null, targets));
		mongo.getCollection("users").updateOne(new Document("_id", HOST), new Document("$set",
				new Document("emailSendsInWindow", 78).append("windowStartedAt", java.util.Date.from(NOW))));
		publish().andExpect(status().isOk());
		awaitJob(EVENT);
		assertThat(mail.attempts()).hasSize(22);
		assertThat(events.findById(EVENT).orElseThrow().getGuests()).hasSize(25);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void keepsThePublicationAndGuestsAfterPartialOrTotalProviderFailure(boolean partial) throws Exception {
		events.insert(event(EVENT, EventStatus.DRAFT, null, guest(101), guest(102), guest(103), guest(104), guest(105)));
		if (partial) {
			mail.enqueueResult(EmailDeliveryResult.success());
		}
		for (int count = 0; count < 3; count++) { mail.enqueueResult(EmailDeliveryResult.failure(EmailSendFailureCode.PROVIDER_UNAVAILABLE)); }
		publish().andExpect(status().isOk());
		awaitJob(EVENT);
		assertThat(mail.attempts()).hasSize(partial ? 4 : 3);
		assertThat(mail.messages()).hasSize(partial ? 1 : 0);
		var persisted = events.findById(EVENT).orElseThrow();
		assertThat(persisted.getStatus()).isEqualTo(EventStatus.PUBLISHED);
		assertThat(persisted.getGuests()).hasSize(5);
	}

	@Test
	void generatedOpenApiMatchesTheUpdatedDescriptionsAndDocumentsSuccess() throws Exception {
		String generated = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String versioned = java.nio.file.Files.readString(java.nio.file.Path.of("docs/openapi.json"));
		var actual = JsonPath.parse(generated);
		var expected = JsonPath.parse(versioned);
		for (String suffix : List.of("/publish", "/guests", "/guests/batch", "/dashboard", "/invitations/send")) {
			String method = suffix.equals("/dashboard") ? "get" : "post";
			String path = "$.paths['/api/events/{id}" + suffix + "']." + method;
			assertThat(actual.<String>read(path + ".description")).isEqualTo(expected.<String>read(path + ".description"));
			String success = suffix.startsWith("/guests") ? "201" : "200";
			assertThat(actual.<Object>read(path + ".responses['" + success + "']")).isNotNull();
		}
	}

	private ResultActions publish() throws Exception { return execute(post(PATH + "/publish"), null); }
	private ResultActions add(String email) throws Exception {
		return execute(post(PATH + "/guests"), new Document("name", "Invitado").append("email", email).toJson());
	}

	private ResultActions addNewGuest(boolean batch) throws Exception {
		if (!batch) { return add("new@example.com"); }
		return execute(post(PATH + "/guests/batch"), """
				{"guests":[{"name":"Nuevo","email":"new@example.com"}]}
				""");
	}

	private ResultActions manual(String guestId) throws Exception {
		return execute(post(PATH + "/invitations/send"), new Document("guestIds", List.of(guestId)).toJson());
	}

	private ResultActions execute(MockHttpServletRequestBuilder request, String body) throws Exception {
		if (body != null) { request.contentType("application/json").content(body); }
		var principal = new AuthenticatedUser(HOST, "Anfitrión", "host@example.com", "unused-test-hash", "UTC", true);
		return mvc.perform(request.with(user(principal)).with(csrf()));
	}

	private Gate blockDelivery(String email) {
		var gate = new Gate();
		doAnswer(call -> { gate.pause(); return call.callRealMethod(); })
				.when(mail).send(argThat(message -> email.equals(message.recipient())));
		return gate;
	}

	private void awaitJob(String eventId) throws InterruptedException {
		assertThat(completed.poll(25, TimeUnit.SECONDS)).isNotNull().extracting(AutomaticInvitationJob::eventId).isEqualTo(eventId);
	}

	private void assertRecipients(String... addresses) {
		assertThat(mail.attempts()).extracting(InvitationEmail::recipient).containsExactly(addresses);
	}

	private static class Gate {
		private final CountDownLatch arrived = new CountDownLatch(1);
		private final CountDownLatch untilReleased = new CountDownLatch(1);

		void pause() throws InterruptedException {
			arrived.countDown();
			assertThat(untilReleased.await(15, TimeUnit.SECONDS)).isTrue();
		}

		void arrived() throws InterruptedException { assertThat(arrived.await(15, TimeUnit.SECONDS)).isTrue(); }
		void release() { untilReleased.countDown(); }
	}
}

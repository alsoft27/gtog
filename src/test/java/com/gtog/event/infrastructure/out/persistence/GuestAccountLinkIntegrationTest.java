package com.gtog.event.infrastructure.out.persistence;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.port.out.EventGuestRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.ParticipantAccountLookupPort;
import com.gtog.user.infrastructure.out.persistence.UserDocument;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;

import static com.gtog.UserTestFixtures.verified;
import static com.gtog.event.GuestTestFixtures.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class GuestAccountLinkIntegrationTest {
	private static final String EVENT = "linked-event";
	private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");
	private static final GuestAccountLink LINK = new GuestAccountLink("participant", "identity@example.com");
	private final MongoTemplate mongo;
	private final EventRepositoryPort events;
	private final EventGuestRepositoryPort guests;
	private final ParticipantAccountLookupPort accounts;
	private Guest first;
	private Guest second;

	GuestAccountLinkIntegrationTest(MongoTemplate mongo, EventRepositoryPort events, EventGuestRepositoryPort guests,
			ParticipantAccountLookupPort accounts) {
		this.mongo = mongo;
		this.events = events;
		this.guests = guests;
		this.accounts = accounts;
	}

	@BeforeEach
	void setUp() {
		assertThat(mongo.getDb().getName()).isEqualTo("gtog_test");
		mongo.remove(new Query(), EventDocument.class);
		mongo.remove(new Query(), GuestResponseDocument.class);
		mongo.remove(new Query(), EventCommentDocument.class);
		mongo.remove(new Query(), UserDocument.class);
		first = guest(1);
		second = guest(2);
		events.insert(event(EVENT, EventStatus.PUBLISHED, null, first, second));
	}

	@Test
	void historicalDocumentStaysUnlinkedUntilTheExplicitWrite() {
		Document originalGuest = storedGuests().getFirst();
		assertThat(originalGuest).doesNotContainKeys("userId", "identityEmail");
		assertThat(current().getGuest(first.getId()).getAccountLink()).isNull();
		assertThat(guests.bindGuestAccount(EVENT, first.getToken(), LINK)).isTrue();
		Document linked = storedGuests().getFirst();
		assertThat(linked.getString("userId")).isEqualTo(LINK.userId());
		assertThat(linked.getString("identityEmail")).isEqualTo(LINK.identityEmail());
		linked.remove("userId");
		linked.remove("identityEmail");
		assertThat(linked).isEqualTo(originalGuest);
	}

	@Test
	void staleSaveCannotEraseTheLinkAndFreshWritesPreserveIt() {
		Event stale = current();
		assertThat(guests.bindGuestAccount(EVENT, first.getToken(), LINK)).isTrue();
		assertThatThrownBy(() -> events.updateExisting(stale)).isInstanceOf(OptimisticLockingFailureException.class);

		Event fresh = current();
		var contact = fresh.getGuest(first.getId()).editContact("New contact", "new-contact@example.com", null, phone -> phone);
		guests.updateGuest(EVENT, fresh.getHostId(), fresh.getVersion(), contact);
		Event saved = events.updateExisting(current());
		assertThat(saved.getVersion()).isEqualTo(stale.getVersion() + 3);
		assertThat(saved.getGuest(first.getId()).getAccountLink()).isEqualTo(LINK);
		assertThat(saved.getGuest(first.getId()).getEmail()).isEqualTo("new-contact@example.com");
	}

	@Test
	void concurrentGuestsCannotClaimTheSameUserEvenWithDifferentEmails() throws Exception {
		var anotherEmail = new GuestAccountLink(LINK.userId(), "different@example.com");
		assertConcurrentUniqueness(LINK, anotherEmail);
	}

	@Test
	void concurrentGuestsCannotClaimTheSameNormalizedEmailEvenWithDifferentUserIds() throws Exception {
		var anotherUser = new GuestAccountLink("other", " IDENTITY@EXAMPLE.COM ");
		assertConcurrentUniqueness(LINK, anotherUser);
	}

	@Test
	void concurrentRequestsCannotReassignTheSameGuest() throws Exception {
		long version = current().getVersion();
		var another = new GuestAccountLink("other", "other@example.com");
		assertThat(concurrently(() -> guests.bindGuestAccount(EVENT, first.getToken(), LINK),
				() -> guests.bindGuestAccount(EVENT, first.getToken(), another))).containsExactlyInAnyOrder(true, false);
		Event stored = current();
		GuestAccountLink winner = stored.getGuest(first.getId()).getAccountLink();
		assertThat(winner).isIn(LINK, another);
		assertThat(guests.bindGuestAccount(EVENT, first.getToken(), winner)).isFalse();
		assertThat(stored.getVersion()).isEqualTo(version + 1);
		assertThat(current().getVersion()).isEqualTo(stored.getVersion());
	}

	@Test
	void bindingRequiresTheIndividualTokenOfThePublishedEvent() {
		long version = current().getVersion();
		assertThat(guests.bindGuestAccount(EVENT, null, LINK)).isFalse();
		assertThat(guests.bindGuestAccount(EVENT, token(99), LINK)).isFalse();
		Event other = events.insert(event("other", EventStatus.DRAFT, null, guest(3)));
		assertThat(guests.bindGuestAccount(EVENT, other.getGuests().getFirst().getToken(), LINK)).isFalse();
		assertThat(guests.bindGuestAccount(other.getId(), other.getGuests().getFirst().getToken(), LINK)).isFalse();
		assertThat(current().getVersion()).isEqualTo(version);
		assertThat(events.findById(other.getId()).orElseThrow().getVersion()).isEqualTo(other.getVersion());
	}

	@Test
	void bindingPreservesTheExistingResponseAndCommentDocuments() {
		var option = current().getResponseOptions().getFirst();
		var response = new GuestResponseDocument(EVENT, first.getToken(), List.of(option.id()), NOW, NOW);
		var comment = new EventCommentDocument("existing-comment", EVENT, EventComment.AuthorType.GUEST,
				first.getId(), first.getName(), "Existing text", NOW, "existing-request", 1, true);
		mongo.insert(response);
		mongo.getCollection("responses").updateOne(new Document("guestToken", first.getToken()),
				new Document("$set", new Document("email", "legacy@example.com")));
		mongo.insert(comment);
		var responsesBefore = mongo.getCollection("responses").find().first();
		var commentsBefore = mongo.getCollection("event_comments").find().first();
		assertThat(guests.bindGuestAccount(EVENT, first.getToken(), LINK)).isTrue();
		assertThat(mongo.getCollection("responses").find().first()).isEqualTo(responsesBefore);
		assertThat(mongo.getCollection("event_comments").find().first()).isEqualTo(commentsBefore);
	}

	@Test
	void lookupUsesTheAccountEmailAndActivationState() {
		mongo.insert(verified(LINK.userId(), "Active account", LINK.identityEmail(), "hash", "UTC"));
		mongo.insert(new UserDocument("pending", "Pending account", "pending@example.com", null, null));
		assertThat(accounts.findByEmail(LINK.identityEmail())).hasValueSatisfying(account -> {
			assertThat(account.link()).isEqualTo(LINK);
			assertThat(account.active()).isTrue();
			assertThat(account.name()).isEqualTo("Active account");
		});
		assertThat(accounts.findByEmail("pending@example.com")).hasValueSatisfying(account -> assertThat(account.active()).isFalse());
		assertThat(accounts.findByEmail(first.getEmail())).isEmpty();
	}

	private List<Document> storedGuests() {
		return mongo.getCollection("events").find(new Document("_id", EVENT)).first().getList("guests", Document.class);
	}

	private Event current() {
		return events.findById(EVENT).orElseThrow();
	}

	private void assertConcurrentUniqueness(GuestAccountLink firstLink, GuestAccountLink secondLink) throws Exception {
		long version = current().getVersion();
		assertThat(concurrently(() -> guests.bindGuestAccount(EVENT, first.getToken(), firstLink),
				() -> guests.bindGuestAccount(EVENT, second.getToken(), secondLink))).containsExactlyInAnyOrder(true, false);
		Event stored = current();
		assertThat(stored.getGuests().stream().map(Guest::getAccountLink).filter(java.util.Objects::nonNull)).hasSize(1);
		assertThat(stored.getVersion()).isEqualTo(version + 1);
	}

	private List<Boolean> concurrently(Callable<Boolean> firstWrite, Callable<Boolean> secondWrite) throws Exception {
		var barrier = new CyclicBarrier(2);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var a = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return firstWrite.call(); });
			var b = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return secondWrite.call(); });
			return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
		}
	}
}

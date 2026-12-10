package com.gtog.event.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.gtog.event.GuestTestFixtures.guest;
import static com.gtog.event.GuestTestFixtures.token;
import static com.gtog.event.domain.model.GuestIdentityConflictException.Reason.*;
import static org.assertj.core.api.Assertions.*;

class GuestIdentityPolicyTest {
	private static final String PUBLIC_TOKEN = token(30);
	private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");
	private static final ParticipantAccount PENDING = new ParticipantAccount(
			new GuestAccountLink("pending", "pending@example.com"), "Pending owner", false);
	private static final ParticipantAccount ACTIVE = new ParticipantAccount(
			new GuestAccountLink("active", "active@example.com"), "Active owner", true);

	private final Guest first = guest(1);
	private final Guest second = guest(2);
	private final Guest remembered = Guest.joinPublicInvitation("Anonymous", null, null, token(3), phone -> phone, NOW);
	private final Map<String, ParticipantAccount> accounts = Map.of(PENDING.link().identityEmail(), PENDING,
			ACTIVE.link().identityEmail(), ACTIVE);
	private final GuestIdentityPolicy policy = new GuestIdentityPolicy(email -> Optional.ofNullable(accounts.get(email)));
	private Event event;

	@BeforeEach
	void setUp() {
		event = Event.reconstituteBuilder().id("event").hostId("host").title("Event").status(EventStatus.PUBLISHED)
				.modality(Modality.IN_PERSON).startsAt(LocalDate.of(2027, 1, 1).atStartOfDay())
				.timeZone("UTC").responseOptions(List.of()).guests(List.of(first, second, remembered))
				.publicInvitation(new PublicInvitation(true, PUBLIC_TOKEN)).build();
	}

	@Test
	void pendingEmailSelectsItsParticipationEvenFromAnotherIndividualLink() {
		event.bindGuestAccount(second.getToken(), PENDING.link());
		var resolution = resolve(first.getToken(), null, null, null, " PENDING@Example.com ");
		assertThat(resolution.guest().getId()).isEqualTo(second.getId());
		assertThat(resolution.account()).isEqualTo(PENDING);
		assertThat(event.getGuest(first.getId())).isSameAs(first);
	}

	@Test
	void pendingEmailSelectsItsParticipationFromAPublicLinkWithoutTheOriginalCookie() {
		event.bindGuestAccount(second.getToken(), PENDING.link());
		assertThat(resolve(null, PUBLIC_TOKEN, null, null, PENDING.link().identityEmail()).guest().getId())
				.isEqualTo(second.getId());
	}

	@Test
	void sessionIdentityOverridesTheSubmittedEmailAndSelectsItsOwnParticipation() {
		event.bindGuestAccount(second.getToken(), ACTIVE.link());
		var resolution = resolve(first.getToken(), null, remembered.getToken(), ACTIVE, "not an email");
		assertThat(resolution.guest().getId()).isEqualTo(second.getId());
		assertThat(resolution.identityEmail()).isEqualTo(ACTIVE.link().identityEmail());
		assertThat(resolution.account().name()).isEqualTo("Active owner");
	}

	@Test
	void activeAccountRequiresItsSessionEvenIfTheRequesterHasTheTokenAndOmitsTheEmail() {
		event.bindGuestAccount(second.getToken(), ACTIVE.link());
		assertConflict(() -> resolve(second.getToken(), null, null, null, null), AUTHENTICATION_REQUIRED);
		assertConflict(() -> resolve(first.getToken(), null, null, null, ACTIVE.link().identityEmail()), AUTHENTICATION_REQUIRED);
	}

	@Test
	void anotherSessionCannotClaimAnAlreadyLinkedInvitation() {
		event.bindGuestAccount(first.getToken(), PENDING.link());
		assertConflict(() -> resolve(first.getToken(), null, null, ACTIVE, null), ALREADY_LINKED);
		var resolution = resolve(first.getToken(), PUBLIC_TOKEN, null, ACTIVE, null);
		assertThat(resolution.guest()).isNull();
		assertThat(resolution.account()).isEqualTo(ACTIVE);
		assertThat(event.getGuest(first.getId()).getAccountLink()).isEqualTo(PENDING.link());
	}

	@Test
	void onlyTheIndividualLinkCanSelectAnAnonymousParticipationForBinding() {
		assertThat(resolve(null, PUBLIC_TOKEN, remembered.getToken(), null, PENDING.link().identityEmail()).guest()).isNull();
		assertThat(resolve(null, PUBLIC_TOKEN, remembered.getToken(), ACTIVE, null).guest()).isNull();
		assertThat(resolve(remembered.getToken(), null, null, null, PENDING.link().identityEmail()).guest()).isSameAs(remembered);
		assertThat(resolve(null, PUBLIC_TOKEN, remembered.getToken(), null, null).guest()).isSameAs(remembered);
	}

	@Test
	void hostContactDoesNotSelectAParticipationByEmail() {
		var resolution = resolve(null, PUBLIC_TOKEN, first.getToken(), null, first.getEmail());
		assertThat(resolution.guest()).isNull();
		assertThat(resolution.account()).isNull();
		assertThat(resolution.identityEmail()).isEqualTo(first.getEmail());
	}

	@Test
	void cookieOnItsOwnCannotAuthorizeAnEvent() {
		assertThatThrownBy(() -> resolve(null, token(99), remembered.getToken(), ACTIVE, null))
				.isInstanceOf(InvitationNotFoundException.class);
	}

	@Test
	void bindingPreservesContactAndTokenAndRejectsReplacingOrDuplicatingTheLink() {
		var linked = event.bindGuestAccount(first.getToken(), ACTIVE.link());
		assertThat(linked.getEmail()).isEqualTo(first.getEmail());
		assertThat(linked.getId()).isEqualTo(first.getId());
		assertThat(linked.getToken()).isEqualTo(first.getToken());
		assertThat(event.bindGuestAccount(first.getToken(), ACTIVE.link())).isSameAs(linked);
		assertConflict(() -> event.bindGuestAccount(first.getToken(), PENDING.link()), ALREADY_LINKED);
		assertConflict(() -> event.updateGuest(first.getId(), first), ALREADY_LINKED);
		assertConflict(() -> event.bindGuestAccount(second.getToken(), new GuestAccountLink("different", " ACTIVE@EXAMPLE.COM ")),
				ALREADY_PARTICIPATING);
		assertConflict(() -> event.bindGuestAccount(second.getToken(), new GuestAccountLink("active", "different@example.com")),
				ALREADY_PARTICIPATING);
		assertThat(event.getGuest(second.getId())).isSameAs(second);
		var edited = event.updateGuest(first.getId(), linked.editContact("Changed", "different@example.com", null, phone -> phone));
		assertThat(edited.getAccountLink()).isEqualTo(ACTIVE.link());
	}

	private GuestIdentityPolicy.Resolution resolve(String personal, String publicToken, String cookie,
			ParticipantAccount session, String email) {
		return policy.resolveForResponse(event, new GuestIdentityPolicy.Access(personal, publicToken, cookie), session, email);
	}

	private void assertConflict(Runnable action, GuestIdentityConflictException.Reason reason) {
		assertThatThrownBy(action::run).isInstanceOfSatisfying(GuestIdentityConflictException.class,
				exception -> assertThat(exception.reason()).isEqualTo(reason));
	}
}

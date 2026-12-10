package com.gtog.event.domain.model;

import com.gtog.event.domain.port.out.ParticipantAccountLookupPort;

import static com.gtog.event.domain.model.GuestIdentityConflictException.Reason.*;

public final class GuestIdentityPolicy {
	private final ParticipantAccountLookupPort accounts;

	public GuestIdentityPolicy(ParticipantAccountLookupPort accounts) {
		this.accounts = accounts;
	}

	public Resolution resolveForResponse(Event event, Access access, ParticipantAccount session, String submittedEmail) {
		Guest personalGuest = findGuest(event, access.individualToken());
		var publicLink = event.getPublicInvitation();
		boolean publicAccess = publicLink.enabled() && access.publicToken() != null
				&& access.publicToken().equals(publicLink.token());
		if (event.getStatus() == EventStatus.DRAFT || (personalGuest == null && !publicAccess)) {
			throw new InvitationNotFoundException();
		}
		Guest rememberedGuest = publicAccess ? findGuest(event, access.cookieToken()) : null;
		if (rememberedGuest != null && rememberedGuest.getSource() != GuestSource.PUBLIC_LINK) { rememberedGuest = null; }

		if (session != null) {
			if (!session.active()) { throw new GuestIdentityConflictException(AUTHENTICATION_REQUIRED); }
			if (personalGuest != null && personalGuest.getAccountLink() != null
					&& !session.link().equals(personalGuest.getAccountLink())) {
				if (!publicAccess) { throw new GuestIdentityConflictException(ALREADY_LINKED); }
				personalGuest = null;
			}
			return resolveByEmail(event, personalGuest, publicAccess, session.link().identityEmail(), session);
		}

		String email = GuestAccountLink.normalizeEmail(submittedEmail);
		if (email != null) {
			ParticipantAccount account = accounts.findByEmail(email).orElse(null);
			requireAnonymousAccess(account);
			return resolveByEmail(event, personalGuest, publicAccess, email, account);
		}

		Guest guest = personalGuest != null ? personalGuest : rememberedGuest;
		if (guest == null || guest.getAccountLink() == null) { return new Resolution(guest, null, null); }
		var link = guest.getAccountLink();
		ParticipantAccount account = accounts.findByEmail(link.identityEmail())
				.filter(value -> link.equals(value.link())).orElseThrow(() -> new GuestIdentityConflictException(ACCOUNT_UNAVAILABLE));
		requireAnonymousAccess(account);
		return new Resolution(guest, link.identityEmail(), account);
	}

	private Resolution resolveByEmail(Event event, Guest personalGuest, boolean publicAccess, String email,
			ParticipantAccount account) {
		var linkedGuest = event.getGuests().stream().filter(guest -> {
			var link = guest.getAccountLink();
			return link != null && (email.equals(link.identityEmail()) || (account != null && account.link().conflictsWith(link)));
		}).findFirst();
		if (linkedGuest.isPresent()) {
			Guest guest = linkedGuest.get();
			if (account == null || !account.link().equals(guest.getAccountLink())) {
				throw new GuestIdentityConflictException(ACCOUNT_UNAVAILABLE);
			}
			return new Resolution(guest, email, account);
		}
		if (personalGuest != null && personalGuest.getAccountLink() == null) {
			return new Resolution(personalGuest, email, account);
		}
		if (!publicAccess) { throw new GuestIdentityConflictException(ALREADY_LINKED); }
		return new Resolution(null, email, account);
	}

	private static void requireAnonymousAccess(ParticipantAccount account) {
		if (account != null && account.active()) { throw new GuestIdentityConflictException(AUTHENTICATION_REQUIRED); }
	}

	private static Guest findGuest(Event event, String token) {
		return token == null ? null : event.getGuests().stream().filter(guest -> token.equals(guest.getToken()))
				.findFirst().orElse(null);
	}

	public record Access(String individualToken, String publicToken, String cookieToken) {
		@Override public String toString() { return "GuestIdentityAccess[redacted]"; }
	}

	// guest ausente indica alta nueva, sujeta a la política de inscripción pública.
	public record Resolution(Guest guest, String identityEmail, ParticipantAccount account) {
		@Override public String toString() { return "GuestIdentityResolution[redacted]"; }
	}
}

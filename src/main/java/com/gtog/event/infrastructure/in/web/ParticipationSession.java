package com.gtog.event.infrastructure.in.web;

import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.ParticipantAccount;
import com.gtog.user.infrastructure.out.security.AuthenticatedUser;

final class ParticipationSession {
	private ParticipationSession() {}

	static ParticipantAccount from(AuthenticatedUser principal) {
		return principal == null ? null : new ParticipantAccount(
				new GuestAccountLink(principal.getUserId(), principal.getUsername()), principal.getName(), principal.isEmailVerified());
	}
}

package com.gtog.user.infrastructure.out.persistence;

import java.util.Optional;

import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.ParticipantAccount;
import com.gtog.event.domain.port.out.ParticipantAccountLookupPort;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import org.springframework.stereotype.Component;

@Component
class ParticipantAccountLookupAdapter implements ParticipantAccountLookupPort {
	private final UserRepositoryPort users;

	ParticipantAccountLookupAdapter(UserRepositoryPort users) {
		this.users = users;
	}

	@Override
	public Optional<ParticipantAccount> findByEmail(String normalizedEmail) {
		return users.findByEmail(normalizedEmail).map(user -> new ParticipantAccount(
				new GuestAccountLink(user.getId(), user.getEmail()), user.getName(), user.isEmailVerified()));
	}
}

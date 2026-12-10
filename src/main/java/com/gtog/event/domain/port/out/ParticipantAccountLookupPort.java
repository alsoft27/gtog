package com.gtog.event.domain.port.out;

import java.util.Optional;

import com.gtog.event.domain.model.ParticipantAccount;

public interface ParticipantAccountLookupPort {
	Optional<ParticipantAccount> findByEmail(String normalizedEmail);
}

package com.gtog.event.domain.port.out;

import java.util.function.Supplier;

import com.gtog.event.domain.model.ParticipantAccount;

public interface ParticipantAccountWritePort extends ParticipantAccountLookupPort {
	ParticipantAccount createPending(String name, String identityEmail);
	boolean fenceAccount(ParticipantAccount account);
	<T> T withAccountLock(String userId, Supplier<T> operation);
	void requestVerification(String identityEmail);
}

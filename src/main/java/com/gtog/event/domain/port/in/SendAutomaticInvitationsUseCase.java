package com.gtog.event.domain.port.in;

import java.util.function.Consumer;

import com.gtog.event.domain.model.AutomaticInvitationJob;
import com.gtog.event.domain.model.InvitationSendStatus;

public interface SendAutomaticInvitationsUseCase {
	void sendAutomatically(AutomaticInvitationJob job, Consumer<InvitationSendStatus> outcome);
}

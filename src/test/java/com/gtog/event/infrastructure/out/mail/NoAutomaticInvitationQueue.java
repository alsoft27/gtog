package com.gtog.event.infrastructure.out.mail;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.gtog.event.domain.model.AutomaticInvitationJob;
import com.gtog.event.domain.port.out.AutomaticInvitationQueuePort;

// Los recorridos previos controlan el correo manual. Las pruebas del flujo automático activan su ejecutor.
@Component
@Profile("test & !automatic-invitations-test")
class NoAutomaticInvitationQueue implements AutomaticInvitationQueuePort {
	@Override
	public void submit(AutomaticInvitationJob job) {}
}

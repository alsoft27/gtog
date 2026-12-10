package com.gtog.event.infrastructure.out.persistence;

import org.springframework.stereotype.Component;

import com.gtog.event.domain.model.DeliveryChannel;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.GuestSource;
import com.gtog.event.domain.model.InvitationStatus;

@Component
public class GuestMapper {

	public GuestDocument toDocument(Guest guest) {
		var link = guest.getAccountLink();
		return new GuestDocument(guest.getId(), guest.getName(), guest.getEmail(), guest.getPhoneE164(), guest.getToken(),
				guest.getInvitationStatus().name(), guest.getDeliveryChannel() == null ? null : guest.getDeliveryChannel().name(),
				guest.getSentAt(), guest.getOpenedAt(), guest.getEmailSendCount(), guest.getLastEmailSentAt(),
				guest.getSource().name(), guest.getJoinedAt(),
				link == null ? null : link.userId(), link == null ? null : link.identityEmail());
	}

	public Guest toDomain(GuestDocument document) {
		var link = document.userId() == null && document.identityEmail() == null ? null
				: new GuestAccountLink(document.userId(), document.identityEmail());
		return Guest.reconstitute(document.id(), document.name(), document.email(), document.phoneE164(), document.token(),
				InvitationStatus.valueOf(document.invitationStatus()),
				document.deliveryChannel() == null ? null : DeliveryChannel.valueOf(document.deliveryChannel()),
				document.sentAt(), document.openedAt(), document.emailSendCount() == null ? 0 : document.emailSendCount(), document.lastEmailSentAt(),
				document.source() == null ? GuestSource.HOST : GuestSource.valueOf(document.source()), document.joinedAt(), link);
	}
}

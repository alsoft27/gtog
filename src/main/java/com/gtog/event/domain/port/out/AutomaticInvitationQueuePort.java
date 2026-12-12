package com.gtog.event.domain.port.out;

import java.util.List;

import com.gtog.event.domain.model.AutomaticInvitationJob;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.GuestSource;

public interface AutomaticInvitationQueuePort {
	void submit(AutomaticInvitationJob job);

	default void afterConfirmedWrite(String hostId, String eventId, EventStatus status, List<Guest> guests) {
		if (status != EventStatus.PUBLISHED) { return; }
		var recipients = guests.stream()
				.filter(guest -> guest.getSource() != GuestSource.PUBLIC_LINK && guest.getEmail() != null)
				.map(guest -> new AutomaticInvitationJob.Recipient(guest.getId(), guest.getEmail()))
				.toList();
		if (!recipients.isEmpty()) { submit(new AutomaticInvitationJob(hostId, eventId, recipients)); }
	}
}

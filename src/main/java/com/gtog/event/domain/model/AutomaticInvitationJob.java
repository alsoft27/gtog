package com.gtog.event.domain.model;

import java.util.List;

public record AutomaticInvitationJob(String hostId, String eventId, List<Recipient> recipients) {
	public AutomaticInvitationJob {
		recipients = List.copyOf(recipients);
	}

	public record Recipient(String guestId, String email) {}
}

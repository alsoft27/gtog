package com.gtog.event.domain.model;

public record ParticipationDetail(String eventId, String hostName, InvitationView invitation) {
	public boolean canDownloadCalendar() {
		return InvitationCalendarNotAvailableException.forEvent(invitation.eventType(), invitation.status()) == null;
	}
}

package com.gtog.event.domain.port.in;

public interface DownloadInvitationCalendarUseCase {
	byte[] downloadCalendar(String token);
	byte[] downloadParticipationCalendar(String eventId, String userId);
}

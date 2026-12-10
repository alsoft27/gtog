package com.gtog.event.infrastructure.in.web;

import com.gtog.event.domain.model.ParticipationDetail;

record ParticipationDetailResponse(String eventId, String hostName, InvitationResponse invitation, boolean canDownloadCalendar) {
	static ParticipationDetailResponse from(ParticipationDetail detail) {
		return new ParticipationDetailResponse(detail.eventId(), detail.hostName(),
				InvitationResponse.from(detail.invitation()), detail.canDownloadCalendar());
	}
}

package com.gtog.event.domain.port.in;

import java.util.List;

import com.gtog.event.domain.model.GuestAvailability;
import com.gtog.event.domain.model.GuestIdentityPolicy;
import com.gtog.event.domain.model.GuestResponse;
import com.gtog.event.domain.model.InvitationView;
import com.gtog.event.domain.model.ParticipantAccount;
import com.gtog.event.domain.model.ParticipationDetail;

public interface WriteParticipationUseCase {
	Result write(Command command);
	ParticipationDetail respond(String eventId, String userId, Selection selection);

	sealed interface Selection {
		record FixedDate(Long scheduleVersion, List<String> optionIds, boolean legacyCommentProvided) implements Selection {}
		record DatePoll(Long pollRevision, List<String> candidateDateIds) implements Selection {}
	}

	record Command(GuestIdentityPolicy.Access access, ParticipantAccount session, String name, String email,
			String phone, Selection selection) {
		@Override public String toString() { return "ParticipationCommand[redacted]"; }
	}

	record Result(boolean created, String guestToken, InvitationView invitation, GuestResponse response,
			GuestAvailability availability) {
		@Override public String toString() { return "ParticipationResult[redacted]"; }
	}
}

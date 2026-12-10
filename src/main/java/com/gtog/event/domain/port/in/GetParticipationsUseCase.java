package com.gtog.event.domain.port.in;

import java.util.List;
import com.gtog.event.domain.model.ParticipationDetail;
import com.gtog.event.domain.model.ParticipationSummary;

public interface GetParticipationsUseCase {
	List<ParticipationSummary> list(String userId);
	ParticipationDetail get(String eventId, String userId);
}

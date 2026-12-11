package com.gtog.event.domain.port.in;

public interface DeleteEventUseCase {
	void delete(String hostId, String eventId);
}

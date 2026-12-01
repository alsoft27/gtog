package com.gtog.event.domain.port.in;

import java.util.List;

public record RecordGuestResponseCommand(String token, List<String> responseOptionIds, String comment, String email,
		Long scheduleVersion) {
	@Override
	public String toString() { return "RecordGuestResponseCommand[redacted]"; }
}

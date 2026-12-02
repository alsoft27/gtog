package com.gtog.event.domain.port.in;

import java.util.List;

public record RecordGuestResponseCommand(String token, List<String> responseOptionIds, String email,
		Long scheduleVersion, boolean legacyCommentProvided) {
	@Override
	public String toString() { return "RecordGuestResponseCommand[redacted]"; }
}

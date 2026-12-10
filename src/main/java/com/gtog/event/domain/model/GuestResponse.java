package com.gtog.event.domain.model;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

public record GuestResponse(String eventId, String guestToken, List<String> responseOptionIds,
		Instant answeredAt, Instant updatedAt) {

	public GuestResponse {
		responseOptionIds = requireValidSelection(responseOptionIds);
	}

	public static List<String> requireValidSelection(List<String> optionIds) {
		if (optionIds == null || optionIds.isEmpty()
				|| optionIds.stream().anyMatch(id -> id == null || id.isBlank())
				|| new HashSet<>(optionIds).size() != optionIds.size()) {
			throw new InvalidResponseOptionException();
		}
		return List.copyOf(optionIds);
	}

	public static GuestResponse create(Event event, String token, List<String> optionIds, Instant now) {
		validateSelection(event, optionIds, now);
		return new GuestResponse(event.getId(), token, optionIds, now, now);
	}

	public static void validateSelection(Event event, List<String> optionIds, Instant now) {
		if (event.getEventType() != EventType.FIXED_DATE) { throw new EventScheduleConflictException(); }
		event.requireAcceptingResponses(now);
		if (requireValidSelection(optionIds).stream().anyMatch(id ->
				event.getResponseOptions().stream().noneMatch(option -> option.id().equals(id)))) {
			throw new InvalidResponseOptionException();
		}
	}

	public boolean confirmsAttendance(Collection<ResponseOption> currentOptions) {
		return currentOptions.stream().anyMatch(option -> option.countsAsAttendance()
				&& responseOptionIds.contains(option.id()));
	}

	@Override
	public String toString() { return "GuestResponse[redacted]"; }
}

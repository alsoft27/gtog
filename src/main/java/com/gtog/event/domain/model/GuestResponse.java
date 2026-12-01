package com.gtog.event.domain.model;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public record GuestResponse(String eventId, String guestToken, List<String> responseOptionIds, String comment,
		String email, Instant answeredAt, Instant updatedAt) {

	private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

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

	public static GuestResponse create(Event event, String token, List<String> optionIds, String comment, String email, Instant now) {
		if (event.getEventType() != EventType.FIXED_DATE) { throw new EventScheduleConflictException(); }
		event.requireAcceptingResponses(now);
		if (optionIds == null || optionIds.stream().anyMatch(id ->
				event.getResponseOptions().stream().noneMatch(option -> option.id().equals(id)))) {
			throw new InvalidResponseOptionException();
		}
		String normalizedComment = comment == null || comment.isBlank() ? null : comment;
		if (normalizedComment != null && !event.isAllowComment()) {
			throw new ResponseCommentNotAllowedException();
		}
		if (normalizedComment != null && normalizedComment.length() > 500) {
			throw new ResponseCommentTooLongException();
		}
		String normalizedEmail = email == null || email.isBlank() ? null : email.strip().toLowerCase(Locale.ROOT);
		if (normalizedEmail != null && !EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
			throw new InvalidResponseEmailException();
		}
		return new GuestResponse(event.getId(), token, optionIds, normalizedComment, normalizedEmail, now, now);
	}

	public boolean confirmsAttendance(Collection<ResponseOption> currentOptions) {
		return currentOptions.stream().anyMatch(option -> option.countsAsAttendance()
				&& responseOptionIds.contains(option.id()));
	}

	@Override
	public String toString() { return "GuestResponse[redacted]"; }
}

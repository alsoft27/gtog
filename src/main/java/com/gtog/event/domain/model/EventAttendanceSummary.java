package com.gtog.event.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record EventAttendanceSummary(Totals totals, List<OptionCount> byOption, List<GuestRow> guests,
		PublicInvitationSummary publicInvitation, EventAvailabilitySummary availability, int totalSelections) {
	public EventAttendanceSummary {
		byOption = List.copyOf(byOption);
		guests = List.copyOf(guests);
	}

	public record Totals(int guests, int answered, int pending, int attending) {}
	public record OptionCount(String optionId, String label, boolean countsAsAttendance, int count, BigDecimal percentage) {}
	public record SelectedOption(String optionId, String label, boolean known) {}
	public record Response(List<SelectedOption> selectedOptions, String comment, Instant answeredAt, Instant updatedAt) {}
	public record GuestRow(Guest guest, boolean answered, Response response) {}
	public record PublicInvitationSummary(boolean enabled, long joined, int limit, boolean open) {}

	public EventAttendanceSummary withPublicInvitation(Event event, Instant now, PublicJoinLimits limits) {
		return new EventAttendanceSummary(totals, byOption, guests, new PublicInvitationSummary(
				event.isPublicInvitationEnabled(), event.publicJoinedCount(), limits.maxPublicGuests(), event.canJoinPublicInvitation(now, limits)), availability, totalSelections);
	}

	public static EventAttendanceSummary calculate(Event event, List<GuestResponse> responses) {
		Map<String, GuestResponse> byToken = new HashMap<>();
		for (GuestResponse response : responses) {
			if (event.getId().equals(response.eventId())) { byToken.put(response.guestToken(), response); }
		}
		Map<String, ResponseOption> options = new HashMap<>();
		for (ResponseOption option : event.getResponseOptions()) { options.put(option.id(), option); }
		Map<String, Integer> counts = new HashMap<>();
		List<GuestRow> rows = new ArrayList<>();
		int answered = 0;
		int attending = 0;
		int totalSelections = 0;
		// guests[] es la fuente de pertenencia: una respuesta sin invitado vivo nunca entra en los totales.
		for (Guest guest : event.getGuests()) {
			GuestResponse response = byToken.get(guest.getToken());
			if (response == null) {
				rows.add(new GuestRow(guest, false, null));
				continue;
			}
			answered++;
			List<SelectedOption> selected = new ArrayList<>();
			for (String id : response.responseOptionIds()) {
				ResponseOption option = options.get(id);
				if (option != null) { counts.merge(id, 1, Integer::sum); }
				selected.add(new SelectedOption(id, option == null ? null : option.label(), option != null));
			}
			totalSelections += selected.size();
			if (response.confirmsAttendance(options.values())) { attending++; }
			rows.add(new GuestRow(guest, true, new Response(List.copyOf(selected),
					response.comment(), response.answeredAt(), response.updatedAt())));
		}
		int respondents = answered;
		var byOption = event.getResponseOptions().stream().map(option -> {
			int count = counts.getOrDefault(option.id(), 0);
			BigDecimal percentage = respondents == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(100L * count)
					.divide(BigDecimal.valueOf(respondents), 2, RoundingMode.HALF_UP);
			return new OptionCount(option.id(), option.label(), option.countsAsAttendance(), count, percentage);
		}).toList();
		return new EventAttendanceSummary(new Totals(rows.size(), answered, rows.size() - answered, attending),
				byOption, rows, null, null, totalSelections);
	}
}

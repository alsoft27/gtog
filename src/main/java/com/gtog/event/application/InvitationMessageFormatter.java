package com.gtog.event.application;

import java.text.BreakIterator;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import com.gtog.event.domain.model.Venue;
import com.gtog.event.domain.model.EventSchedule;
import com.gtog.event.domain.model.FixedDateSchedule;
import com.gtog.event.domain.model.DatePollSchedule;

public final class InvitationMessageFormatter {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.forLanguageTag("es"));
	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm", Locale.forLanguageTag("es"));
	private InvitationMessageFormatter() {}

	public static String singleLine(String value) {
		return value.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ").strip();
	}

	public static String venue(Venue venue) {
		return singleLine(venue.placeName()) + " — " + singleLine(venue.address());
	}

	static String responseDeadline(LocalDateTime deadline) {
		return "Plazo para responder: " + deadline.format(DATE_TIME);
	}

	public static String scheduleAndLocation(EventSchedule schedule, LocalDateTime responseDeadline, String venue, String platform) {
		if (schedule instanceof FixedDateSchedule fixed) {
			var dates = fixed.dates();
			return "Inicio: " + (fixed.startsAt() == null ? dates.startDate().format(DATE) : fixed.startsAt().format(DATE_TIME))
					+ (dates.endDate() == null ? "" : "\nFin: " + (fixed.endsAt() == null
							? dates.endDate().format(DATE) : fixed.endsAt().format(DATE_TIME)))
					+ "\nZona horaria: " + fixed.timeZone() + "\n"
					+ (venue != null ? "Lugar: " + venue : "Plataforma: " + singleLine(platform)) + "\n";
		}
		DatePollSchedule poll = (DatePollSchedule) schedule;
		var date = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.forLanguageTag("es"));
		var time = DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("es"));
		StringBuilder text = new StringBuilder("Fecha por definir.\nFechas propuestas:\n");
		for (var candidate : poll.candidateDates()) {
			text.append("- ").append(candidate.date().format(date));
			text.append(candidate.startTime() == null ? " (sin hora definida)" : " a las " + candidate.startTime().format(time)).append("\n");
		}
		return text.append("Zona horaria: ").append(poll.timeZone()).append("\n")
				.append(responseDeadline(responseDeadline)).append("\n")
				.append(venue != null ? "Lugar: " + venue : "Plataforma: " + singleLine(platform)).append("\n").toString();
	}

	public static String abbreviate(String value, int maxGraphemes) {
		if (maxGraphemes < 3) { throw new IllegalArgumentException("Grapheme limit must accommodate the ellipsis"); }
		String text = singleLine(value);
		BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
		iterator.setText(text);
		int count = 0;
		int prefixEnd = 0;
		for (int boundary = iterator.next(); boundary != BreakIterator.DONE; boundary = iterator.next()) {
			count++;
			if (count == maxGraphemes - 3) { prefixEnd = boundary; }
			if (count > maxGraphemes) { return text.substring(0, prefixEnd) + "..."; }
		}
		return text;
	}
}

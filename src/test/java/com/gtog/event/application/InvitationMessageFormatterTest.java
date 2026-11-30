package com.gtog.event.application;

import java.time.LocalDate;
import java.time.LocalTime;

import com.gtog.event.domain.model.FixedDateFields;
import com.gtog.event.domain.model.FixedDateSchedule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class InvitationMessageFormatterTest {
	@Test void formatsDateOnlyAndExplicitMidnightWithoutAnInventedEnd() {
		var day = LocalDate.of(2027, 5, 10);
		var plain = FixedDateSchedule.create(new FixedDateFields(day, null, null, null), "UTC");
		assertThat(InvitationMessageFormatter.scheduleAndLocation(plain, null, "Sala", null))
				.contains("Inicio: 10/05/2027\n", "Lugar: Sala").doesNotContain("00:00", "Fin:");
		var timed = FixedDateSchedule.create(new FixedDateFields(day, LocalTime.MIDNIGHT, day.plusDays(1), null), "UTC");
		assertThat(InvitationMessageFormatter.scheduleAndLocation(timed, null, "Sala", null))
				.contains("Inicio: 10/05/2027 00:00\n", "Fin: 11/05/2027\n");
	}

	@ParameterizedTest @ValueSource(strings = { "👨‍👩‍👧‍👦", "🇪🇸", "👍🏽" })
	void truncationKeepsTheEntireGraphemeAtTheCutBoundary(String emoji) {
		String input = "a".repeat(96) + emoji + "b".repeat(10);
		assertThat(InvitationMessageFormatter.abbreviate(input, 100)).isEqualTo("a".repeat(96) + emoji + "...");
	}
	@ParameterizedTest @ValueSource(ints = { 99, 100, 101 })
	void theLimitIncludesTheThreeEllipsisGraphemes(int length) {
		String input = "a".repeat(length);
		assertThat(InvitationMessageFormatter.abbreviate(input, 100)).isEqualTo(length <= 100 ? input : "a".repeat(97) + "...");
	}
}

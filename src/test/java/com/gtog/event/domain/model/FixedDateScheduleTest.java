package com.gtog.event.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixedDateScheduleTest {
	private static final LocalDateTime START = LocalDateTime.of(2027, 3, 28, 1, 30);
	private static final LocalDateTime END = LocalDateTime.of(2027, 3, 28, 4, 30);

	@Test void preservesLocalTimesAcrossADaylightSavingTransitionWithoutFreezingUtcInstants() {
		var schedule = FixedDateSchedule.create(START, END, "Europe/Madrid");
		assertThat(schedule.type()).isEqualTo(EventType.FIXED_DATE);
		assertThat(schedule.startsAt()).isEqualTo(START);
		assertThat(schedule.endsAt()).isEqualTo(END);
		assertThat(schedule.timeZone()).isEqualTo("Europe/Madrid");
		assertThat(schedule.startsAtInstant()).isEqualTo(Instant.parse("2027-03-28T00:30:00Z"));
		assertThat(schedule.endsAtInstant()).isEqualTo(Instant.parse("2027-03-28T02:30:00Z"));
	}

	@Test void rejectsAnInvalidTimeZoneWithTheExistingDomainException() {
		assertThatThrownBy(() -> FixedDateSchedule.create(START, END, "Unknown/Zone"))
				.isInstanceOf(InvalidTimeZoneException.class);
	}

	@Test void rejectsAnEndBeforeTheStartWithTheExistingDomainException() {
		assertThatThrownBy(() -> FixedDateSchedule.create(START, START.minusMinutes(1), "UTC"))
				.isInstanceOf(InvalidEventPeriodException.class);
	}

	@Test void rejectsAnEndEqualToTheStart() {
		assertThatThrownBy(() -> FixedDateSchedule.create(START, START, "UTC"))
				.isInstanceOf(InvalidEventPeriodException.class);
	}

	@Test void acceptsNoDeadlineAndADeadlineExactlyAtTheStart() {
		var schedule = FixedDateSchedule.create(START, END, "UTC");
		assertThatCode(() -> schedule.validateResponseDeadline(null)).doesNotThrowAnyException();
		assertThatCode(() -> schedule.validateResponseDeadline(START)).doesNotThrowAnyException();
	}

	@Test void rejectsADeadlineAfterTheStartWithTheExistingDomainException() {
		var schedule = FixedDateSchedule.create(START, END, "UTC");
		assertThatThrownBy(() -> schedule.validateResponseDeadline(START.plusNanos(1)))
				.isInstanceOf(InvalidResponseDeadlineException.class);
	}

	@Test void dateOnlyDoesNotProduceAnInstantAndAllowsADeadlineOnTheStartDay() {
		var day = LocalDate.of(2027, 5, 10);
		var schedule = FixedDateSchedule.create(new FixedDateFields(day, null, null, null), "Europe/Madrid");
		assertThat(schedule.startsAt()).isNull();
		assertThat(schedule.endsAt()).isNull();
		assertThat(schedule.startsAtInstant()).isNull();
		assertThat(schedule.endsAtInstant()).isNull();
		assertThatCode(() -> schedule.validateResponseDeadline(day.atTime(23, 59))).doesNotThrowAnyException();
		assertThatThrownBy(() -> schedule.validateResponseDeadline(day.plusDays(1).atStartOfDay()))
				.isInstanceOf(InvalidResponseDeadlineException.class);
		var firstMoment = Instant.parse("2027-05-09T22:00:00Z");
		assertThat(schedule.isBeforeStart(firstMoment.minusNanos(1))).isTrue();
		assertThat(schedule.isBeforeStart(firstMoment)).isFalse();
	}

	@ParameterizedTest
	@CsvSource({"2027-03-28,2027-03-28T22:00:00Z", "2027-10-31,2027-10-31T23:00:00Z"})
	void untimedEndUsesTheNextLocalDayAcrossBothClockChanges(String date, String exclusiveLimit) {
		var day = LocalDate.parse(date);
		var limit = Instant.parse(exclusiveLimit);
		var sameDay = FixedDateSchedule.create(new FixedDateFields(day, LocalTime.NOON, null, null), "Europe/Madrid");
		var datedEnd = FixedDateSchedule.create(new FixedDateFields(day.minusDays(1), null, day, null), "Europe/Madrid");
		for (var schedule : java.util.List.of(sameDay, datedEnd)) {
			assertThat(schedule.hasEnded(limit.minusNanos(1))).isFalse();
			assertThat(schedule.hasEnded(limit)).isTrue();
			assertThat(schedule.hasEnded(limit.plusNanos(1))).isTrue();
			assertThat(schedule.endsAtInstant()).isNull();
		}
	}

	@Test void explicitMidnightIsAnExactInstantEvenWithoutAStartTime() {
		var day = LocalDate.of(2027, 5, 10);
		var schedule = FixedDateSchedule.create(new FixedDateFields(day, null, day, LocalTime.MIDNIGHT), "UTC");
		assertThat(schedule.endsAtInstant()).isEqualTo(Instant.parse("2027-05-10T00:00:00Z"));
		assertThat(schedule.hasEnded(schedule.endsAtInstant().minusNanos(1))).isFalse();
		assertThat(schedule.hasEnded(schedule.endsAtInstant())).isTrue();
		var startsAtMidnight = FixedDateSchedule.create(new FixedDateFields(day, LocalTime.MIDNIGHT, null, null), "UTC");
		assertThat(startsAtMidnight.startsAtInstant()).isEqualTo(schedule.endsAtInstant());
	}

	@Test void validatesOnlyTheDatesAndTimesActuallyPresent() {
		var day = LocalDate.of(2027, 5, 10);
		for (var bad : java.util.List.of(new FixedDateFields(day, null, null, LocalTime.NOON),
				new FixedDateFields(day, null, day.minusDays(1), null),
				new FixedDateFields(day, LocalTime.NOON, day, LocalTime.NOON))) {
			assertThatThrownBy(() -> FixedDateSchedule.create(bad, "UTC")).isInstanceOf(InvalidEventPeriodException.class);
		}
		assertThatCode(() -> FixedDateSchedule.create(new FixedDateFields(day, null, day, null), "UTC"))
				.doesNotThrowAnyException();
	}

	@Test void creationAndEditingKeepTheEventAndItsTypedScheduleConsistent() {
		var event = Event.builder().hostId("host").title("Cena").startsAt(START).endsAt(END)
				.timeZone("Europe/Madrid").modality(Modality.IN_PERSON)
				.venue(new Venue("Sala", "Dirección", 0.0, 0.0, "place", null)).build();
		assertThat(event.getEventType()).isEqualTo(EventType.FIXED_DATE);
		assertThat(event.getSchedule()).isInstanceOf(FixedDateSchedule.class);
		var replacement = START.plusDays(10);
		event.edit(new EventEdit("Cena editada", null, replacement, replacement.plusHours(2), "America/Bogota",
				Modality.IN_PERSON, null, null, false, true, replacement.minusDays(1)));
		var schedule = (FixedDateSchedule) event.getSchedule();
		assertThat(event.getEventType()).isEqualTo(EventType.FIXED_DATE);
		assertThat(event.getStartsAt()).isEqualTo(schedule.startsAt()).isEqualTo(replacement);
		assertThat(event.getEndsAt()).isEqualTo(schedule.endsAt()).isEqualTo(replacement.plusHours(2));
		assertThat(event.getTimeZone()).isEqualTo(schedule.timeZone()).isEqualTo("America/Bogota");
		assertThat(event.startsAtInstant()).isEqualTo(schedule.startsAtInstant());
		assertThat(event.endsAtInstant()).isEqualTo(schedule.endsAtInstant());
	}
}

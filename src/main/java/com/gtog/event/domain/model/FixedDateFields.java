package com.gtog.event.domain.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public record FixedDateFields(LocalDate startDate, LocalTime startTime, LocalDate endDate, LocalTime endTime) {
	public static FixedDateFields fromLegacy(LocalDateTime startsAt, LocalDateTime endsAt) {
		return new FixedDateFields(startsAt == null ? null : startsAt.toLocalDate(),
				startsAt == null ? null : startsAt.toLocalTime(), endsAt == null ? null : endsAt.toLocalDate(),
				endsAt == null ? null : endsAt.toLocalTime());
	}

	public LocalDateTime startsAt() {
		return startDate == null || startTime == null ? null : startDate.atTime(startTime);
	}

	public LocalDateTime endsAt() {
		return endDate == null || endTime == null ? null : endDate.atTime(endTime);
	}
}

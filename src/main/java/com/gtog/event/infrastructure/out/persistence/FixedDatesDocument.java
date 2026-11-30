package com.gtog.event.infrastructure.out.persistence;

import java.time.LocalDate;
import java.time.LocalTime;

import com.gtog.event.domain.model.FixedDateFields;

record FixedDatesDocument(String startDate, String startTime, String endDate, String endTime) {
	static FixedDatesDocument from(FixedDateFields dates) {
		return new FixedDatesDocument(text(dates.startDate()), text(dates.startTime()),
				text(dates.endDate()), text(dates.endTime()));
	}

	FixedDateFields toDomain() {
		return new FixedDateFields(startDate == null ? null : LocalDate.parse(startDate),
				startTime == null ? null : LocalTime.parse(startTime), endDate == null ? null : LocalDate.parse(endDate),
				endTime == null ? null : LocalTime.parse(endTime));
	}

	private static String text(Object value) { return value == null ? null : value.toString(); }
}

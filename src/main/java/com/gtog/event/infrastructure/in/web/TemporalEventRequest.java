package com.gtog.event.infrastructure.in.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import com.gtog.event.domain.model.FixedDateFields;
import com.gtog.event.domain.model.EventType;

public interface TemporalEventRequest {
	EventType eventType();
	LocalDateTime startsAt();
	LocalDateTime endsAt();
	LocalDate startDate();
	LocalTime startTime();
	LocalDate endDate();
	LocalTime endTime();

	default FixedDateFields fixedDates() {
		return startDate() == null && startTime() == null && endDate() == null && endTime() == null
				? null : new FixedDateFields(startDate(), startTime(), endDate(), endTime());
	}
}

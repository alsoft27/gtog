package com.gtog.event.domain.model;

import java.time.LocalDateTime;

public record EventEdit(
		String title,
		String description,
		LocalDateTime startsAt,
		LocalDateTime endsAt,
		String timeZone,
		Modality modality,
		Venue venue,
		OnlineAccess onlineAccess,
		Boolean allowResponseChange,
		LocalDateTime responseDeadline, EventType eventType, FixedDateFields fixedDates) {
	public EventEdit(String title, String description, LocalDateTime startsAt, LocalDateTime endsAt, String timeZone,
			Modality modality, Venue venue, OnlineAccess onlineAccess, boolean allowResponseChange,
			LocalDateTime responseDeadline, EventType eventType) {
		this(title, description, startsAt, endsAt, timeZone, modality, venue, onlineAccess,  allowResponseChange,
				responseDeadline, eventType, null);
	}

	public EventEdit(String title, String description, LocalDateTime startsAt, LocalDateTime endsAt, String timeZone,
			Modality modality, Venue venue, OnlineAccess onlineAccess, boolean allowResponseChange,
			LocalDateTime responseDeadline) {
		this(title, description, startsAt, endsAt, timeZone, modality, venue, onlineAccess,  allowResponseChange, responseDeadline, null);
	}
}

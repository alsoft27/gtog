package com.gtog.event.domain.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

public record FixedDateSchedule(FixedDateFields dates, String timeZone) implements EventSchedule {
	public FixedDateSchedule(LocalDateTime startsAt, LocalDateTime endsAt, String timeZone) {
		this(FixedDateFields.fromLegacy(startsAt, endsAt), timeZone);
	}

	public static FixedDateSchedule create(LocalDateTime startsAt, LocalDateTime endsAt, String timeZone) {
		return create(FixedDateFields.fromLegacy(startsAt, endsAt), timeZone);
	}

	public static FixedDateSchedule create(FixedDateFields dates, String timeZone) {
		ZoneId zone = EventSchedule.zone(timeZone);
		if (dates.startDate() == null) { throw new InvalidEventPeriodException("startDate is required"); }
		if (dates.endDate() == null && dates.endTime() != null) {
			throw new InvalidEventPeriodException("endTime requires endDate");
		}
		if (dates.endDate() != null && dates.endDate().isBefore(dates.startDate())) {
			throw new InvalidEventPeriodException("endDate must not be before startDate");
		}
		var startsAt = dates.startsAt();
		var endsAt = dates.endsAt();
		if (startsAt != null && endsAt != null && (!endsAt.isAfter(startsAt)
				|| !endsAt.atZone(zone).toInstant().isAfter(startsAt.atZone(zone).toInstant()))) {
			throw new InvalidEventPeriodException(startsAt, endsAt);
		}
		return new FixedDateSchedule(dates, timeZone);
	}

	static FixedDateSchedule reconstitute(LocalDateTime startsAt, LocalDateTime endsAt, String timeZone) {
		return new FixedDateSchedule(startsAt, endsAt, timeZone);
	}

	@Override public void validateResponseDeadline(LocalDateTime deadline) {
		if (deadline == null) { return; }
		if (startsAt() != null && deadline.isAfter(startsAt())) {
			throw new InvalidResponseDeadlineException(deadline, startsAt());
		}
		if (startsAt() == null && deadline.toLocalDate().isAfter(dates.startDate())) {
			throw new InvalidResponseDeadlineException("responseDeadline must not be after startDate");
		}
	}

	public boolean isBeforeStart(Instant now) {
		var start = startsAtInstant();
		return start == null ? now.atZone(ZoneId.of(timeZone)).toLocalDate().isBefore(dates.startDate()) : now.isBefore(start);
	}

	@Override public boolean hasEnded(Instant now) {
		var end = endsAtInstant();
		if (end != null) { return !now.isBefore(end); }
		var lastDay = dates.endDate() == null ? dates.startDate() : dates.endDate();
		return !now.isBefore(lastDay.plusDays(1).atStartOfDay(ZoneId.of(timeZone)).toInstant());
	}

	void validateOnlineAccess(OnlineAccess access) {
		if (dates.startTime() == null && access != null && access.linkVisibility() == LinkVisibility.HOURS_BEFORE) {
			throw new StartTimeRequiredForVisibilityException();
		}
	}

	@Override public EventType type() { return EventType.FIXED_DATE; }
	public LocalDateTime startsAt() { return dates.startsAt(); }
	public LocalDateTime endsAt() { return dates.endsAt(); }
	public Instant startsAtInstant() { return toInstant(startsAt()); }
	public Instant endsAtInstant() { return toInstant(endsAt()); }
	private Instant toInstant(LocalDateTime time) {
		return time == null ? null : time.atZone(ZoneId.of(timeZone)).toInstant();
	}
}

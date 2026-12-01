package com.gtog.event.infrastructure.out.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("events")
public class EventDocument {

	@Id
	private final String id;
	private final String hostId;
	private final String title;
	private final String description;
	private final LocalDateTime startsAt;
	private final LocalDateTime endsAt;
	private final String timeZone;
	private final String modality;
	private final String status;
	private final List<ResponseOptionDocument> responseOptions;
	private final boolean allowComment;
	private final boolean allowResponseChange;
	private final LocalDateTime responseDeadline;
	private final VenueDocument venue;
	private final OnlineAccessDocument onlineAccess;
	private final Instant cancelledAt;
	private final String cancellationReason;
	@Version
	private final Long version;
	private final List<GuestDocument> guests;
	private final PublicInvitationDocument publicInvitation;
	private final String eventType;
	private final DatePollDocument datePoll;
	private final FixedDatesDocument fixedDates;
	private final Long scheduleVersion;

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version) {
		this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
				allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt, cancellationReason,
				version, List.of());
	}

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests) {
		this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
				allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt, cancellationReason,
				version, guests, null);
	}

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests,
			PublicInvitationDocument publicInvitation) {
		this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
				allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt, cancellationReason,
				version, guests, publicInvitation, null);
	}

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests,
			PublicInvitationDocument publicInvitation, String eventType) {
		this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
				allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt, cancellationReason,
				version, guests, publicInvitation, eventType, null);
	}

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests,
			PublicInvitationDocument publicInvitation, String eventType, DatePollDocument datePoll) {
			this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
					allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt,
					cancellationReason, version, guests, publicInvitation, eventType, datePoll, null);
	}

	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests,
			PublicInvitationDocument publicInvitation, String eventType, DatePollDocument datePoll, FixedDatesDocument fixedDates) {
		this(id, hostId, title, description, startsAt, endsAt, timeZone, modality, status, responseOptions,
				allowComment, allowResponseChange, responseDeadline, venue, onlineAccess, cancelledAt, cancellationReason,
				version, guests, publicInvitation, eventType, datePoll, fixedDates, null);
	}

	@PersistenceCreator
	public EventDocument(String id, String hostId, String title, String description, LocalDateTime startsAt,
			LocalDateTime endsAt, String timeZone, String modality, String status,
			List<ResponseOptionDocument> responseOptions, boolean allowComment, boolean allowResponseChange,
			LocalDateTime responseDeadline, VenueDocument venue, OnlineAccessDocument onlineAccess,
			Instant cancelledAt, String cancellationReason, Long version, List<GuestDocument> guests,
			PublicInvitationDocument publicInvitation, String eventType, DatePollDocument datePoll, FixedDatesDocument fixedDates,
			Long scheduleVersion) {
		this.id = id;
		this.hostId = hostId;
		this.title = title;
		this.description = description;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.timeZone = timeZone;
		this.modality = modality;
		this.status = status;
		this.responseOptions = responseOptions;
		this.allowComment = allowComment;
		this.allowResponseChange = allowResponseChange;
		this.responseDeadline = responseDeadline;
		this.venue = venue;
		this.onlineAccess = onlineAccess;
		this.cancelledAt = cancelledAt;
		this.cancellationReason = cancellationReason;
		this.version = version;
		this.guests = guests == null ? List.of() : List.copyOf(guests);
		this.publicInvitation = publicInvitation;
		this.eventType = eventType;
		this.datePoll = datePoll;
		this.fixedDates = fixedDates;
		this.scheduleVersion = scheduleVersion;
	}

	public String getId() {
		return id;
	}

	public String getHostId() {
		return hostId;
	}

	public String getTitle() {
		return title;
	}

	public String getDescription() {
		return description;
	}

	public LocalDateTime getStartsAt() {
		return startsAt;
	}

	public LocalDateTime getEndsAt() {
		return endsAt;
	}

	public String getTimeZone() {
		return timeZone;
	}

	public String getModality() {
		return modality;
	}

	public String getStatus() {
		return status;
	}

	public List<ResponseOptionDocument> getResponseOptions() {
		return responseOptions;
	}

	public boolean isAllowComment() {
		return allowComment;
	}

	public boolean isAllowResponseChange() {
		return allowResponseChange;
	}

	public LocalDateTime getResponseDeadline() {
		return responseDeadline;
	}

	public VenueDocument getVenue() {
		return venue;
	}

	public OnlineAccessDocument getOnlineAccess() {
		return onlineAccess;
	}

	public Instant getCancelledAt() {
		return cancelledAt;
	}

	public String getCancellationReason() {
		return cancellationReason;
	}

	public List<GuestDocument> getGuests() {
		return guests;
	}

	public Long getVersion() {
		return version;
	}
	FixedDatesDocument getFixedDates() { return fixedDates; }
	long getScheduleVersion() { return scheduleVersion == null ? 0L : scheduleVersion; }
	public DatePollDocument getDatePoll() { return datePoll; }
	public String getEventType() { return eventType; }
	public PublicInvitationDocument getPublicInvitation() { return publicInvitation; }
}

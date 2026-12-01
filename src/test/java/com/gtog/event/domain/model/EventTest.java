package com.gtog.event.domain.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventTest {

	private static final LocalDateTime STARTS_AT = LocalDateTime.of(2026, 9, 1, 20, 0);
	private static final LocalDateTime ENDS_AT = LocalDateTime.of(2026, 9, 1, 23, 0);
	private static final String TIME_ZONE = "Europe/Madrid";

	@Test
	void createSetsStatusDraft() {
		Event event = createEvent();

		assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
	}

	@Test
	void createGeneratesNonNullUniqueId() {
		Event first = createEvent();
		Event second = createEvent();

		assertThat(first.getId()).isNotNull();
		assertThat(first.getId()).isNotEqualTo(second.getId());
	}

	@Test
	void createSetsVersionNull() {
		Event event = createEvent();

		assertThat(event.getVersion()).isNull();
	}

	@Test
	void startsAtInstantAndEndsAtInstantAreComputedFromLocalTimeAndTimeZone() {
		Event event = createEvent();

		assertThat(event.startsAtInstant()).isEqualTo(STARTS_AT.atZone(ZoneOffset.of("+02:00")).toInstant());
		assertThat(event.endsAtInstant()).isEqualTo(ENDS_AT.atZone(ZoneOffset.of("+02:00")).toInstant());
	}

	@Test
	void doesNotAllowEndsAtBeforeStartsAt() {
		LocalDateTime endsAt = STARTS_AT.minusHours(1);

		assertThatThrownBy(() -> baseBuilder().endsAt(endsAt).build())
				.isInstanceOf(InvalidEventPeriodException.class);
	}

	@Test
	void doesNotAllowEndsAtEqualToStartsAt() {
		assertThatThrownBy(() -> baseBuilder().endsAt(STARTS_AT).build())
				.isInstanceOf(InvalidEventPeriodException.class);
	}

	@Test
	void rejectsInvalidTimeZone() {
		assertThatThrownBy(() -> baseBuilder().timeZone("Not/AZone").build())
				.isInstanceOf(InvalidTimeZoneException.class);
	}

	@Test
	void rejectsNullTitle() {
		assertThatThrownBy(() -> baseBuilder().title(null).build()).isInstanceOf(BlankEventTitleException.class);
	}

	@Test
	void rejectsBlankTitle() {
		assertThatThrownBy(() -> baseBuilder().title("   ").build()).isInstanceOf(BlankEventTitleException.class);
	}

	@Test
	void reconstitutesAnExistingEventWithoutRevalidating() {
		List<ResponseOption> responseOptions = List.of(ResponseOption.create("Asisto", true));
		Event event = Event.reconstituteBuilder()
				.id("event-1")
				.hostId("host-1")
				.title("Cumpleaños")
				.description("Descripción")
				.startsAt(STARTS_AT)
				.endsAt(ENDS_AT)
				.timeZone(TIME_ZONE)
				.modality(Modality.IN_PERSON)
				.status(EventStatus.PUBLISHED)
				.responseOptions(responseOptions)
				.allowComment(true)
				.allowResponseChange(false)
				.version(3L)
				.build();

		assertThat(event.getId()).isEqualTo("event-1");
		assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
		assertThat(event.getVersion()).isEqualTo(3L);
		assertThat(event.getResponseOptions()).isEqualTo(responseOptions);
		assertThat(event.isAllowComment()).isTrue();
		assertThat(event.isAllowResponseChange()).isFalse();
	}

	@Test
	void createAppliesDefaultResponseOptionsWhenNoneProvided() {
		Event event = createEvent();

		assertThat(event.getResponseOptions()).hasSize(2);
		assertThat(event.getResponseOptions().get(0).label()).isEqualTo("Asisto");
		assertThat(event.getResponseOptions().get(0).countsAsAttendance()).isTrue();
		assertThat(event.getResponseOptions().get(1).label()).isEqualTo("No asisto");
		assertThat(event.getResponseOptions().get(1).countsAsAttendance()).isFalse();
	}

	@Test
	void createAcceptsProvidedResponseOptions() {
		Event event = createEvent(List.of(
				new ResponseOptionDraft("Voy", true),
				new ResponseOptionDraft("No voy", false),
				new ResponseOptionDraft("Quizas", false)));

		assertThat(event.getResponseOptions()).extracting(ResponseOption::label)
				.containsExactly("Voy", "No voy", "Quizas");
		assertThat(event.getResponseOptions()).allSatisfy(option -> assertThat(option.id()).isNotNull());
	}

	@Test
	void createRejectsFewerThanTwoResponseOptions() {
		List<ResponseOptionDraft> drafts = List.of(new ResponseOptionDraft("Asisto", true));

		assertThatThrownBy(() -> createEvent(drafts)).isInstanceOf(InvalidResponseOptionCountException.class);
	}

	@Test
	void createRejectsMoreThanFiveResponseOptions() {
		List<ResponseOptionDraft> drafts = List.of(
				new ResponseOptionDraft("A", true),
				new ResponseOptionDraft("B", false),
				new ResponseOptionDraft("C", false),
				new ResponseOptionDraft("D", false),
				new ResponseOptionDraft("E", false),
				new ResponseOptionDraft("F", false));

		assertThatThrownBy(() -> createEvent(drafts)).isInstanceOf(InvalidResponseOptionCountException.class);
	}

	@Test
	void createRejectsResponseOptionsWithoutAnyCountingAsAttendance() {
		List<ResponseOptionDraft> drafts = List.of(
				new ResponseOptionDraft("Asisto", false),
				new ResponseOptionDraft("No asisto", false));

		assertThatThrownBy(() -> createEvent(drafts)).isInstanceOf(NoAttendanceResponseOptionException.class);
	}

	@Test
	void createRejectsDuplicateResponseOptionLabels() {
		List<ResponseOptionDraft> drafts = List.of(
				new ResponseOptionDraft("Asisto", true),
				new ResponseOptionDraft("Asisto", false));

		assertThatThrownBy(() -> createEvent(drafts)).isInstanceOf(DuplicateResponseOptionLabelException.class);
	}

	@Test
	void createRejectsBlankResponseOptionLabel() {
		List<ResponseOptionDraft> drafts = List.of(
				new ResponseOptionDraft(" ", true),
				new ResponseOptionDraft("No asisto", false));

		assertThatThrownBy(() -> createEvent(drafts)).isInstanceOf(BlankResponseOptionLabelException.class);
	}

	@Test
	void createDefaultsAllowCommentToFalseAndAllowResponseChangeToTrue() {
		Event event = createEvent();

		assertThat(event.isAllowComment()).isFalse();
		assertThat(event.isAllowResponseChange()).isTrue();
	}

	@Test
	void createHonoursExplicitAllowCommentAndAllowResponseChange() {
		Event event = baseBuilder().allowComment(true).allowResponseChange(false).build();

		assertThat(event.isAllowComment()).isTrue();
		assertThat(event.isAllowResponseChange()).isFalse();
	}

	@Test
	void createRejectsResponseDeadlineAfterStartsAt() {
		LocalDateTime deadline = STARTS_AT.plusMinutes(1);

		assertThatThrownBy(() -> baseBuilder().responseDeadline(deadline).build())
				.isInstanceOf(InvalidResponseDeadlineException.class);
	}

	@Test
	void createAcceptsResponseDeadlineEqualToStartsAt() {
		Event event = baseBuilder().responseDeadline(STARTS_AT).build();

		assertThat(event.getResponseDeadline()).isEqualTo(STARTS_AT);
	}

	@Test
	void replaceResponseOptionsPreservesIdOfExistingOptionMatchedById() {
		Event event = createEvent();
		String existingId = event.getResponseOptions().get(0).id();

		event.replaceResponseOptions(List.of(
				new ResponseOptionEdit(existingId, "Asisto seguro", true),
				new ResponseOptionEdit(null, "No asisto", false)), Set.of());

		assertThat(event.getResponseOptions().get(0).id()).isEqualTo(existingId);
		assertThat(event.getResponseOptions().get(0).label()).isEqualTo("Asisto seguro");
	}

	@Test
	void replaceResponseOptionsGeneratesNewIdForOptionsWithoutId() {
		Event event = createEvent();

		event.replaceResponseOptions(List.of(
				new ResponseOptionEdit(null, "Asisto", true),
				new ResponseOptionEdit(null, "No asisto", false)), Set.of());

		assertThat(event.getResponseOptions()).allSatisfy(option -> assertThat(option.id()).isNotNull());
	}

	@Test
	void replaceResponseOptionsRejectsAnIdThatDoesNotBelongToTheEvent() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.replaceResponseOptions(List.of(
				new ResponseOptionEdit("unknown-id", "Asisto", true),
				new ResponseOptionEdit(null, "No asisto", false)), Set.of()))
				.isInstanceOf(UnknownResponseOptionIdException.class);
	}

	@Test
	void replaceResponseOptionsValidatesTheResultingListJustLikeCreate() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.replaceResponseOptions(
				List.of(new ResponseOptionEdit(null, "Solo una", true)), Set.of()))
				.isInstanceOf(InvalidResponseOptionCountException.class);
	}

	@Test
	void replaceResponseOptionsDoesNotChangeAllowCommentOrDeadline() {
		Event event = createEvent();

		event.replaceResponseOptions(List.of(
				new ResponseOptionEdit(null, "Asisto", true),
				new ResponseOptionEdit(null, "No asisto", false)), Set.of());

		assertThat(event.isAllowComment()).isFalse();
		assertThat(event.isAllowResponseChange()).isTrue();
		assertThat(event.getResponseDeadline()).isNull();
	}

	@Test
	void doesNotAllowReplacingResponseOptionsWhenEventIsFinished() {
		List<ResponseOption> responseOptions = List.of(ResponseOption.create("Asisto", true),
				ResponseOption.create("No asisto", false));
		Event event = Event.reconstituteBuilder()
				.id("event-1")
				.hostId("host-1")
				.title("Cumpleaños")
				.description("Descripción")
				.startsAt(STARTS_AT)
				.endsAt(ENDS_AT)
				.timeZone(TIME_ZONE)
				.modality(Modality.IN_PERSON)
				.status(EventStatus.FINISHED)
				.responseOptions(responseOptions)
				.allowComment(false)
				.allowResponseChange(true)
				.version(0L)
				.build();

		assertThatThrownBy(() -> event.replaceResponseOptions(List.of(
				new ResponseOptionEdit(null, "Asisto", true),
				new ResponseOptionEdit(null, "No asisto", false)), Set.of()))
				.isInstanceOf(EventNotEditableException.class);
	}

	@Test
	void createRejectsInPersonEventWithoutVenue() {
		assertThatThrownBy(() -> baseBuilder().venue(null).build()).isInstanceOf(MissingVenueException.class);
	}

	@Test
	void createRejectsInPersonEventWithOnlineAccess() {
		assertThatThrownBy(() -> baseBuilder().onlineAccess(anOnlineAccess()).build())
				.isInstanceOf(UnexpectedOnlineAccessException.class);
	}

	@Test
	void createRejectsOnlineEventWithoutOnlineAccess() {
		assertThatThrownBy(() -> baseBuilder().modality(Modality.ONLINE).venue(null).build())
				.isInstanceOf(MissingOnlineAccessException.class);
	}

	@Test
	void createRejectsOnlineEventWithVenue() {
		assertThatThrownBy(() -> baseBuilder().modality(Modality.ONLINE).onlineAccess(anOnlineAccess()).build())
				.isInstanceOf(UnexpectedVenueException.class);
	}

	@Test
	void createAcceptsOnlineEventWithOnlineAccessAndNoVenue() {
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(anOnlineAccess()).build();

		assertThat(event.getOnlineAccess()).isEqualTo(anOnlineAccess());
		assertThat(event.getVenue()).isNull();
	}

	@Test
	void replaceVenueUpdatesTheVenueWhileInPersonAndDraft() {
		Event event = createEvent();
		Venue newVenue = new Venue("Otra sala", "Otra direccion", 0.0, 0.0, "other-place-id", null);

		event.replaceVenue(newVenue);

		assertThat(event.getVenue()).isEqualTo(newVenue);
	}

	@Test
	void replaceVenueRejectsWhenEventIsFinished() {
		Event event = Event.reconstituteBuilder()
				.id("event-1")
				.hostId("host-1")
				.title("Cumpleaños")
				.description("Descripción")
				.startsAt(STARTS_AT)
				.endsAt(ENDS_AT)
				.timeZone(TIME_ZONE)
				.modality(Modality.IN_PERSON)
				.status(EventStatus.FINISHED)
				.responseOptions(List.of(ResponseOption.create("Asisto", true)))
				.allowComment(false)
				.allowResponseChange(true)
				.venue(aVenue())
				.version(0L)
				.build();

		assertThatThrownBy(() -> event.replaceVenue(aVenue())).isInstanceOf(EventNotEditableException.class);
	}

	@Test
	void replaceVenueReturns409WhenEventIsOnline() {
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(anOnlineAccess()).build();

		assertThatThrownBy(() -> event.replaceVenue(aVenue())).isInstanceOf(ModalityConflictException.class);
	}

	@Test
	void replaceOnlineAccessUpdatesItWhileOnlineAndDraft() {
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(anOnlineAccess()).build();
		OnlineAccess newOnlineAccess = new OnlineAccess("Teams", "https://teams.microsoft.com/x", null, null, null,
				LinkVisibility.ALWAYS, null);

		event.replaceOnlineAccess(newOnlineAccess);

		assertThat(event.getOnlineAccess()).isEqualTo(newOnlineAccess);
	}

	@Test
	void replaceOnlineAccessReturns409WhenEventIsInPerson() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.replaceOnlineAccess(anOnlineAccess()))
				.isInstanceOf(ModalityConflictException.class);
	}

	@Test
	void visibleOnlineAccessIsEmptyWhenEventHasNoOnlineAccess() {
		Event event = createEvent();

		assertThat(event.visibleOnlineAccess(true, Instant.now())).isEmpty();
	}

	@Test
	void visibleOnlineAccessIsAlwaysVisible() {
		OnlineAccess onlineAccess = new OnlineAccess("Zoom", "https://zoom.us/j/123", null, null, null,
				LinkVisibility.ALWAYS, null);
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(onlineAccess).build();
		event.publish();

		assertThat(event.visibleOnlineAccess(false, STARTS_AT.minusYears(1).atZone(ZoneOffset.of("+02:00")).toInstant()))
				.contains(onlineAccess);
	}

	@Test
	void visibleOnlineAccessOnConfirmationRequiresGuestToHaveConfirmed() {
		OnlineAccess onlineAccess = new OnlineAccess("Zoom", "https://zoom.us/j/123", null, null, null,
				LinkVisibility.ON_CONFIRMATION, null);
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(onlineAccess).build();
		event.publish();
		Instant now = STARTS_AT.atZone(ZoneOffset.of("+02:00")).toInstant();

		assertThat(event.visibleOnlineAccess(false, now)).isEmpty();
		assertThat(event.visibleOnlineAccess(true, now)).contains(onlineAccess);
	}

	@Test
	void visibleOnlineAccessHoursBeforeIsHiddenBeforeTheWindow() {
		OnlineAccess onlineAccess = new OnlineAccess("Zoom", "https://zoom.us/j/123", null, null, null,
				LinkVisibility.HOURS_BEFORE, 2);
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(onlineAccess).build();
		event.publish();
		Instant threeHoursBeforeStart = event.startsAtInstant().minus(3, ChronoUnit.HOURS);

		assertThat(event.visibleOnlineAccess(true, threeHoursBeforeStart)).isEmpty();
	}

	@Test
	void visibleOnlineAccessHoursBeforeIsVisibleInsideTheWindow() {
		OnlineAccess onlineAccess = new OnlineAccess("Zoom", "https://zoom.us/j/123", null, null, null,
				LinkVisibility.HOURS_BEFORE, 2);
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(onlineAccess).build();
		event.publish();
		Instant oneHourBeforeStart = event.startsAtInstant().minus(1, ChronoUnit.HOURS);

		assertThat(event.visibleOnlineAccess(false, oneHourBeforeStart)).contains(onlineAccess);
	}

	// --- publish ---

	@Test
	void publishesADraftEventWithVenueAndAtLeastTwoOptions() {
		Event event = createEvent();

		event.publish();

		assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
	}

	@Test
	void publishRejectsWhenNotDraft() {
		Event event = createEvent();
		event.publish();

		assertThatThrownBy(event::publish).isInstanceOf(EventNotPublishableException.class);
	}

	@Test
	void publishRejectsWhenCancelled() {
		Event event = createEvent();
		event.publish();
		event.cancel(null, Instant.now());

		assertThatThrownBy(event::publish).isInstanceOf(EventNotPublishableException.class);
	}

	@Test
	void publishRejectsInPersonEventWithoutVenue() {
		Event event = Event.reconstituteBuilder()
				.id("e-1").hostId("h-1").title("T").startsAt(STARTS_AT).endsAt(ENDS_AT)
				.timeZone(TIME_ZONE).modality(Modality.IN_PERSON).status(EventStatus.DRAFT)
				.responseOptions(List.of(ResponseOption.create("Asisto", true), ResponseOption.create("No", false)))
				.allowComment(false).allowResponseChange(true).version(0L).build();

		assertThatThrownBy(event::publish).isInstanceOf(IncompleteEventForPublishException.class);
	}

	@Test
	void publishRejectsOnlineEventWithoutOnlineAccess() {
		Event event = Event.reconstituteBuilder()
				.id("e-1").hostId("h-1").title("T").startsAt(STARTS_AT).endsAt(ENDS_AT)
				.timeZone(TIME_ZONE).modality(Modality.ONLINE).status(EventStatus.DRAFT)
				.responseOptions(List.of(ResponseOption.create("Asisto", true), ResponseOption.create("No", false)))
				.allowComment(false).allowResponseChange(true).version(0L).build();

		assertThatThrownBy(event::publish).isInstanceOf(IncompleteEventForPublishException.class);
	}

	@Test
	void publishRejectsEventWithFewerThanTwoResponseOptions() {
		Event event = Event.reconstituteBuilder()
				.id("e-1").hostId("h-1").title("T").startsAt(STARTS_AT).endsAt(ENDS_AT)
				.timeZone(TIME_ZONE).modality(Modality.IN_PERSON).status(EventStatus.DRAFT)
				.responseOptions(List.of(ResponseOption.create("Asisto", true)))
				.allowComment(false).allowResponseChange(true).venue(aVenue()).version(0L).build();

		assertThatThrownBy(event::publish).isInstanceOf(IncompleteEventForPublishException.class);
	}

	// --- cancel ---

	@Test
	void cancelsAPublishedEventWithCancelledAtAndReason() {
		Event event = createEvent();
		event.publish();
		Instant now = Instant.parse("2026-08-01T10:00:00Z");

		event.cancel("Imprevisto", now);

		assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
		assertThat(event.getCancelledAt()).isEqualTo(now);
		assertThat(event.getCancellationReason()).isEqualTo("Imprevisto");
	}

	@Test
	void cancelsWithNullReasonWhenNoReasonGiven() {
		Event event = createEvent();
		event.publish();

		event.cancel(null, Instant.now());

		assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
		assertThat(event.getCancellationReason()).isNull();
	}

	@Test
	void cancelRejectsWhenEventIsInDraft() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.cancel(null, Instant.now()))
				.isInstanceOf(EventNotCancellableException.class);
	}

	@Test
	void cancelRejectsWhenEventIsAlreadyCancelled() {
		Event event = createEvent();
		event.publish();
		event.cancel(null, Instant.now());

		assertThatThrownBy(() -> event.cancel(null, Instant.now()))
				.isInstanceOf(EventNotCancellableException.class);
	}

	// --- edit ---

	@Test
	void editUpdatesTitleAndBasicFields() {
		Event event = createEvent();

		event.edit(new EventEdit("Boda", "Nueva desc", STARTS_AT, ENDS_AT, TIME_ZONE, Modality.IN_PERSON,
				null, null, true, false, null));

		assertThat(event.getTitle()).isEqualTo("Boda");
		assertThat(event.getDescription()).isEqualTo("Nueva desc");
		assertThat(event.isAllowComment()).isTrue();
		assertThat(event.isAllowResponseChange()).isFalse();
	}

	@Test
	void editRejectsWhenEventIsCancelled() {
		Event event = createEvent();
		event.publish();
		event.cancel(null, Instant.EPOCH);

		assertThatThrownBy(() -> event.edit(new EventEdit("Boda", null, STARTS_AT, ENDS_AT, TIME_ZONE,
				Modality.IN_PERSON, aVenue(), null, false, true, null)))
				.isInstanceOf(EventNotEditableException.class);
	}

	@Test
	void editRejectsBlankTitle() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.edit(new EventEdit("  ", null, STARTS_AT, ENDS_AT, TIME_ZONE,
				Modality.IN_PERSON, null, null, false, true, null)))
				.isInstanceOf(BlankEventTitleException.class);
	}

	@Test
	void editUpdatesVenueWhenModalityDoesNotChange() {
		Event event = createEvent();
		Venue newVenue = new Venue("Sala B", "Calle nueva", 0.0, 0.0, "place-b", null);

		event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE, Modality.IN_PERSON,
				newVenue, null, false, true, null));

		assertThat(event.getVenue()).isEqualTo(newVenue);
	}

	@Test
	void editChangesModalityToOnlineWhenOnlineAccessProvided() {
		Event event = createEvent();

		event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE, Modality.ONLINE,
				null, anOnlineAccess(), false, true, null));

		assertThat(event.getModality()).isEqualTo(Modality.ONLINE);
		assertThat(event.getOnlineAccess()).isEqualTo(anOnlineAccess());
		assertThat(event.getVenue()).isNull();
	}

	@Test
	void editRejectsModalityChangeToOnlineWithoutOnlineAccess() {
		Event event = createEvent();

		assertThatThrownBy(() -> event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE,
				Modality.ONLINE, null, null, false, true, null)))
				.isInstanceOf(ModalityChangedWithoutLocationException.class);
	}

	@Test
	void editRejectsModalityChangeToInPersonWithoutVenue() {
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(anOnlineAccess()).build();

		assertThatThrownBy(() -> event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE,
				Modality.IN_PERSON, null, null, false, true, null)))
				.isInstanceOf(ModalityChangedWithoutLocationException.class);
	}

	@Test
	void editChangesModalityToInPersonDiscardsOnlineAccess() {
		Event event = baseBuilder().modality(Modality.ONLINE).venue(null).onlineAccess(anOnlineAccess()).build();

		event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE, Modality.IN_PERSON,
				aVenue(), null, false, true, null));

		assertThat(event.getModality()).isEqualTo(Modality.IN_PERSON);
		assertThat(event.getVenue()).isEqualTo(aVenue());
		assertThat(event.getOnlineAccess()).isNull();
	}

	@Test
	void editRejectsResponseDeadlineAfterStartsAt() {
		Event event = createEvent();
		LocalDateTime deadline = STARTS_AT.plusMinutes(1);

		assertThatThrownBy(() -> event.edit(new EventEdit("T", null, STARTS_AT, ENDS_AT, TIME_ZONE,
				Modality.IN_PERSON, null, null, false, true, deadline)))
				.isInstanceOf(InvalidResponseDeadlineException.class);
	}

	private Event createEvent() {
		return baseBuilder().build();
	}

	private Event createEvent(List<ResponseOptionDraft> responseOptionDrafts) {
		return baseBuilder().responseOptions(responseOptionDrafts).build();
	}

	private Event.Builder baseBuilder() {
		return Event.builder()
				.hostId("host-1")
				.title("Cumpleaños")
				.description("Descripción")
				.startsAt(STARTS_AT)
				.endsAt(ENDS_AT)
				.timeZone(TIME_ZONE)
				.modality(Modality.IN_PERSON)
				.venue(aVenue());
	}

	private Venue aVenue() {
		return new Venue("Sala Apolo", "Carrer Nou de la Rambla, 113, Barcelona", 41.3767, 2.1662,
				"ChIJT7Xj1uOipBIRdKY0X_0V7Xk", null);
	}

	private OnlineAccess anOnlineAccess() {
		return new OnlineAccess("Zoom", "https://zoom.us/j/123", null, null, null, LinkVisibility.ALWAYS, null);
	}
}

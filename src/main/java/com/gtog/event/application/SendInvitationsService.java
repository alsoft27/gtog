package com.gtog.event.application;

import static com.gtog.shared.operational.Operation.AUTOMATIC_INVITATIONS;
import static com.gtog.shared.operational.Operation.MANUAL_INVITATIONS;

import com.gtog.shared.operational.OperationalMailControl;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gtog.event.domain.model.*;
import com.gtog.event.domain.port.in.SendAutomaticInvitationsUseCase;
import com.gtog.event.domain.port.in.SendInvitationsCommand;
import com.gtog.event.domain.port.in.SendInvitationsUseCase;
import com.gtog.event.domain.port.out.*;

@Service
public class SendInvitationsService implements SendInvitationsUseCase, SendAutomaticInvitationsUseCase {
	private static final Logger log = LoggerFactory.getLogger(SendInvitationsService.class);
	private final EventRepositoryPort events;
	private final GuestResponseRepositoryPort responses;
	private final GuestEmailSendReservationPort guestReservations;
	private final HostSendQuotaPort quotas;
	private final EmailSendReservationService reservations;
	private final EmailSenderPort sender;
	private final InvitationEmailComposer composer;
	private final EmailSendPolicy policy;
	private final Clock clock;
	private final OperationalMailControl operationalMail;
	private final HostNamesPort hostNames;

	public SendInvitationsService(EventRepositoryPort events, GuestResponseRepositoryPort responses,
			GuestEmailSendReservationPort guestReservations, HostSendQuotaPort quotas, EmailSendReservationService reservations,
			EmailSenderPort sender, InvitationEmailComposer composer, EmailSendPolicy policy, Clock clock, HostNamesPort hostNames, OperationalMailControl operationalMail) {
		this.events = events; this.responses = responses; this.guestReservations = guestReservations; this.quotas = quotas;
		this.reservations = reservations; this.sender = sender; this.composer = composer; this.policy = policy; this.clock = clock; this.operationalMail = operationalMail; this.hostNames = hostNames;
	}

	@Override
	public InvitationSendBatchResult send(SendInvitationsCommand command) {
		Event event = ownedEvent(command.hostId(), command.eventId());
		policy.ensureSendingAllowed(event);
		var selected = InvitationBatchSelection.select(event, command.guestIds(), policy.maxBatch());
		var results = new ArrayList<GuestEmailSendResult>();
		sendSelected(event, command.hostName(), selected, false, results::add);
		return new InvitationSendBatchResult(results, quotas.read(command.hostId(), clock.instant(), policy.maxSendsPerHostPerDay()));
	}

	@Override
	public void sendAutomatically(AutomaticInvitationJob job, Consumer<InvitationSendStatus> outcome) {
		if (!operationalMail.runJob(AUTOMATIC_INVITATIONS, () -> sendAutomaticJob(job, outcome))) {
			job.recipients().forEach(recipient -> outcome.accept(InvitationSendStatus.SKIPPED));
		}
	}

	private void sendAutomaticJob(AutomaticInvitationJob job, Consumer<InvitationSendStatus> outcome) {
		Event event = events.findById(job.eventId()).orElse(null);
		if (event == null || !job.hostId().equals(event.getHostId()) || event.getStatus() != EventStatus.PUBLISHED) {
			job.recipients().forEach(recipient -> outcome.accept(InvitationSendStatus.SKIPPED));
			return;
		}
		var currentGuests = new HashMap<String, Guest>();
		event.getGuests().forEach(guest -> currentGuests.put(guest.getId(), guest));
		var selected = new ArrayList<Guest>();
		for (var recipient : job.recipients()) {
			Guest guest = currentGuests.get(recipient.guestId());
			if (guest != null && Objects.equals(recipient.email(), guest.getEmail())) {
				selected.add(guest);
			} else {
				outcome.accept(InvitationSendStatus.SKIPPED);
			}
		}
		if (!selected.isEmpty()) {
			String hostName = Objects.toString(hostNames.findNames(Set.of(job.hostId())).get(job.hostId()), "El anfitrión");
			sendSelected(event, hostName, selected, true, result -> outcome.accept(result.status()));
		}
	}

	private void sendSelected(Event event, String hostName, List<Guest> selected, boolean automatic,
			Consumer<GuestEmailSendResult> outcome) {
		var operation = automatic ? AUTOMATIC_INVITATIONS : MANUAL_INVITATIONS;
		Set<String> answered = InvitationAnswers.tokens(responses, event);
		EmailSendSkipReason stopped = null;
		int providerFailures = 0;
		for (Guest guest : selected) {
			if (automatic && Thread.currentThread().isInterrupted()) { return; }
			if (stopped != null) { outcome.accept(GuestEmailSendResult.skipped(guest.getId(), stopped)); continue; }
			if (!operationalMail.beforeReservation(operation)) {
				outcome.accept(GuestEmailSendResult.skipped(guest.getId(), EmailSendSkipReason.OPERATION_DISABLED));
				continue;
			}
			EmailSendReservationResult permit;
			try {
				permit = reservations.reserve(event, guest, answered.contains(guest.getToken()), automatic);
			} catch (EventConcurrentModificationException exception) {
				if (!automatic) { throw exception; }
				outcome.accept(GuestEmailSendResult.skipped(guest.getId(), null));
				continue;
			}
			if (permit.reservation() == null) {
				outcome.accept(GuestEmailSendResult.skipped(guest.getId(), permit.reason()));
				if (permit.reason() == EmailSendSkipReason.DAILY_LIMIT) { stopped = permit.reason(); }
				continue;
			}
			var reservation = permit.reservation();
			InvitationEmail email;
			try {
				// Revalidar antes de SMTP: nunca enviar si ya respondió, fue retirado o cambió el contacto.
				Event current = ownedEvent(event.getHostId(), event.getId());
				policy.ensureSendingAllowed(current);
				Guest currentGuest = current.getGuest(guest.getId());
				if (!Objects.equals(currentGuest.getEmail(), guest.getEmail())) { throw new EventConcurrentModificationException(); }
				if (InvitationAnswers.hasAnswer(responses, current, guest)) {
					reservations.compensate(reservation);
					outcome.accept(GuestEmailSendResult.skipped(guest.getId(), EmailSendSkipReason.ALREADY_ANSWERED));
					continue;
				}
				email = composer.compose(current, currentGuest, hostName);
			} catch (EventNotFoundException | EventInvitationSendingNotAllowedException | GuestNotFoundException
					| EventConcurrentModificationException exception) {
				reservations.compensate(reservation);
				if (!automatic) { throw exception; }
				outcome.accept(GuestEmailSendResult.skipped(guest.getId(), null));
				continue;
			} catch (RuntimeException exception) {
				reservations.compensate(reservation);
				throw exception;
			}
			if (!operationalMail.allowRecipient(operation)) {
				reservations.compensate(reservation);
				outcome.accept(GuestEmailSendResult.skipped(guest.getId(), EmailSendSkipReason.OPERATION_DISABLED));
				continue;
			}
			EmailDeliveryResult delivery = deliver(email);
			if (delivery.accepted()) {
				outcome.accept(GuestEmailSendResult.sent(guest.getId(), recordSent(reservation)));
				providerFailures = 0;
			}
			else {
				reservations.compensate(reservation);
				outcome.accept(GuestEmailSendResult.failed(guest.getId(), delivery.code()));
				providerFailures = delivery.code().isProviderFailure() ? providerFailures + 1 : 0;
				if (providerFailures == 3) { stopped = EmailSendSkipReason.PROVIDER_UNAVAILABLE; }
			}
		}
	}

	private Event ownedEvent(String hostId, String eventId) {
		Event event = events.findById(eventId).orElseThrow(() -> new EventNotFoundException(eventId));
		if (!event.getHostId().equals(hostId)) { throw new EventNotFoundException(eventId); }
		return event;
	}

	private EmailDeliveryResult deliver(InvitationEmail email) {
		try { return sender.send(email); }
		catch (RuntimeException exception) {
			log.error("EMAIL_SEND_FAILED exceptionType={} correlationId={}", exception.getClass().getName(), UUID.randomUUID());
			return EmailDeliveryResult.failure(EmailSendFailureCode.PROVIDER_UNAVAILABLE);
		}
	}

	private boolean recordSent(EmailSendReservation reservation) {
		try {
			if (guestReservations.recordSent(reservation.guest(), clock.instant())) { return true; }
			throw new EventConcurrentModificationException();
		}
		catch (RuntimeException exception) {
			// SMTP ya aceptó: conservar las cuotas, informar y nunca reenviar aquí.
			log.error("EMAIL_SENT_RECORDING_FAILED exceptionType={} correlationId={}", exception.getClass().getName(), UUID.randomUUID());
			return false;
		}
	}
}

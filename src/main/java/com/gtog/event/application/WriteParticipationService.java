package com.gtog.event.application;

import java.time.Clock;
import java.time.Instant;

import com.gtog.event.domain.model.*;
import com.gtog.event.domain.port.in.WriteParticipationUseCase;
import com.gtog.event.domain.port.out.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class WriteParticipationService implements WriteParticipationUseCase {
	private static final Logger LOG = LoggerFactory.getLogger(WriteParticipationService.class);
	private final EventRepositoryPort events;
	private final EventGuestRepositoryPort guests;
	private final GuestResponseRepositoryPort responses;
	private final PublicInvitationRepositoryPort invitations;
	private final PublicInvitationService publicGuests;
	private final ParticipantAccountWritePort accounts;
	private final GuestIdentityPolicy identities;
	private final EventConsistencyPort consistency;
	private final Clock clock;
	private final HostNamesPort hostNames;

	WriteParticipationService(EventRepositoryPort events, EventGuestRepositoryPort guests, GuestResponseRepositoryPort responses,
			PublicInvitationRepositoryPort invitations, PublicInvitationService publicGuests, ParticipantAccountWritePort accounts,
			EventConsistencyPort consistency, Clock clock, HostNamesPort hostNames) {
		this.events = events;
		this.guests = guests;
		this.responses = responses;
		this.invitations = invitations;
		this.publicGuests = publicGuests;
		this.accounts = accounts;
		this.identities = new GuestIdentityPolicy(accounts);
		this.consistency = consistency;
		this.clock = clock;
		this.hostNames = hostNames;
	}

	@Override
	public Result write(Command command) {
		Committed committed = consistency.write(() -> persist(command));
		if (committed.verificationEmail() != null) {
			try {
				accounts.requestVerification(committed.verificationEmail());
			} catch (RuntimeException failure) {
				LOG.warn("PARTICIPANT_VERIFICATION_ENQUEUE_FAILED type={}", failure.getClass().getSimpleName());
			}
		}
		return committed.result();
	}

	@Override
	public ParticipationDetail respond(String eventId, String userId, Selection selection) {
		return consistency.write(() -> {
			var part = GuestParticipation.find(events, eventId, userId);
			var event = part.event();
			var now = clock.instant();
			var availability = validateSelection(event, selection, now);
			fenceEvent(event);
			var result = store(event, part.guest(), selection, availability, now, false, true, false, null);
			var hostName = hostNames.findNames(java.util.Set.of(event.getHostId())).get(event.getHostId());
			return new ParticipationDetail(eventId, hostName, result.invitation());
		});
	}

	private void fenceEvent(Event event) {
		if (!events.fenceDependentWrite(event)) { throw new EventConcurrentModificationException(); }
	}

	private Committed persist(Command command) {
		var access = command.access();
		Event event = (access.individualToken() != null ? events.findByGuestToken(access.individualToken())
				: invitations.findByToken(access.publicToken())).orElseThrow(InvitationNotFoundException::new);
		GuestIdentityPolicy.Resolution identity;
		try {
			identity = identities.resolveForResponse(event, access, command.session(), command.email());
		} catch (InvalidGuestEmailException invalid) {
			throw new PublicJoinValidationException(java.util.List.of(new PublicJoinFieldError("email", PublicJoinFieldError.Code.INVALID_EMAIL)));
		}
		Instant now = clock.instant();
		boolean publicEntry = access.publicToken() != null;
		if (publicEntry && !event.acceptsResponses(now)) { throw new PublicJoinConflictException(PublicJoinCode.JOIN_CLOSED); }
		GuestAvailability availability = validateSelection(event, command.selection(), now);
		var account = identity.account();
		Guest guest = identity.guest();
		boolean created = guest == null;
		if (account != null && !accounts.fenceAccount(account)) { throw new ParticipantAccountRaceException(); }
		if (!created) { fenceEvent(event); }
		if (created) {
			String name = command.session() == null ? command.name() : command.session().name();
			guest = publicGuests.addPublicGuest(event, access.publicToken(), name, null, command.phone(), now);
		}
		if (identity.identityEmail() != null && account == null) {
			account = accounts.createPending(guest.getName(), identity.identityEmail());
		}
		boolean newLink = account != null && guest.getAccountLink() == null;
		if (newLink && !guests.bindGuestAccount(event.getId(), guest.getToken(), account.link())) {
			throw new EventConcurrentModificationException();
		}

		boolean samePersonal = guest.getToken().equals(access.individualToken());
		boolean sameCookie = publicEntry && guest.getSource() == GuestSource.PUBLIC_LINK && guest.getToken().equals(access.cookieToken());
		boolean sameSession = command.session() != null && account != null && command.session().link().equals(account.link());
		boolean canSeeInvitation = samePersonal || sameSession;
		String recoverableToken = created || sameCookie ? guest.getToken() : null;
		// Al vincular desde el enlace propio se puede conservar una respuesta inmutable idéntica.
		boolean canReplay = publicEntry && (canSeeInvitation || sameCookie) || newLink && samePersonal;
		var result = store(event, guest, command.selection(), availability, now, created,
				canSeeInvitation, canReplay, recoverableToken);
		return new Committed(result, newLink && !account.active() ? account.link().identityEmail() : null);
	}

	private GuestAvailability validateSelection(Event event, Selection selection, Instant now) {
		return switch (selection) {
			case Selection.FixedDate fixed -> {
				event.requireScheduleVersion(fixed.scheduleVersion());
				GuestResponse.validateSelection(event, fixed.optionIds(), now);
				if (fixed.legacyCommentProvided()) { throw new ResponseCommentRemovedException(); }
				yield null;
			}
			case Selection.DatePoll poll -> GuestAvailability.create(event, poll.pollRevision(), poll.candidateDateIds(), now);
		};
	}

	private Result store(Event event, Guest guest, Selection selection, GuestAvailability availability, Instant now,
			boolean created, boolean canSeeInvitation, boolean canReplay, String recoverableToken) {
		boolean allowChange = event.isAllowResponseChange();
		return switch (selection) {
			case Selection.FixedDate fixed -> {
				var response = new GuestResponse(event.getId(), guest.getToken(), fixed.optionIds(), now, now);
				if (canReplay && !created && !allowChange) {
					var previous = responses.find(event.getId(), guest.getToken());
					if (previous.isPresent() && !sameSelection(previous.get().responseOptionIds(), response.responseOptionIds())) {
						throw new ResponseChangeNotAllowedException();
					}
					response = previous.orElse(response);
					if (previous.isEmpty()) { response = responses.insert(response); }
				} else {
					response = allowChange ? responses.upsert(response) : responses.insert(response);
				}
				yield new Result(created, recoverableToken,
						canSeeInvitation ? InvitationViewFactory.create(event, guest, now, response) : null, response, null);
			}
			case Selection.DatePoll ignored -> {
				var previous = !allowChange ? responses.findAvailability(event.getId(), guest.getToken(), availability.pollRevision())
						: java.util.Optional.<GuestAvailability>empty();
				if (previous.isPresent() && (!canReplay || !sameSelection(previous.get().candidateDateIds(), availability.candidateDateIds()))) {
					throw new ResponseChangeNotAllowedException();
				}
				var stored = previous.orElseGet(() -> responses.saveAvailability(event.getId(), guest.getToken(), availability, allowChange));
				yield new Result(created, recoverableToken,
						canSeeInvitation ? InvitationViewFactory.create(event, guest, now, null, stored) : null, null, stored);
			}
		};
	}

	private static boolean sameSelection(java.util.List<String> first, java.util.List<String> second) {
		return first.size() == second.size() && first.containsAll(second);
	}

	private record Committed(Result result, String verificationEmail) {
		@Override public String toString() { return "CommittedParticipation[redacted]"; }
	}
}

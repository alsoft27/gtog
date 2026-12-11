package com.gtog.event.application;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.Objects;
import java.util.function.Function;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.model.EventConcurrentModificationException;
import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.GuestIdentityConflictException;
import com.gtog.event.domain.model.EventCommentException;
import com.gtog.event.domain.model.EventCommentPolicy;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.port.in.EventWallUseCase;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort.Position;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.gtog.event.domain.port.out.ParticipantAccountWritePort;
import org.springframework.stereotype.Service;

import static com.gtog.event.domain.model.EventCommentException.Reason.*;

@Service
public class EventWallService implements EventWallUseCase {
	private final EventRepositoryPort events;
	private final EventCommentRepositoryPort comments;
	private final Clock clock;
	private final ParticipantAccountWritePort accounts;
	private final EventConsistencyPort consistency;

	public EventWallService(EventRepositoryPort events, EventCommentRepositoryPort comments, Clock clock, ParticipantAccountWritePort accounts,
			EventConsistencyPort consistency) {
		this.events = events;
		this.comments = comments;
		this.clock = clock;
		this.accounts = accounts;
		this.consistency = consistency;
	}

	@Override
	public Page list(Access access, Position before, int limit) {
		var wall = authorize(access);
		var found = comments.findVisible(wall.eventId(), before, limit + 1);
		var visible = found.subList(0, Math.min(found.size(), limit));
		Position cursor = null;
		if (found.size() > limit) {
			var last = visible.getLast();
			cursor = new Position(last.createdAt(), last.id());
		}
		boolean canWrite = wall.policy().canPost() && accountAllowsWrite(access, wall.link());
		return new Page(visible.stream().map(comment -> new View(comment, canWrite && wall.policy().canDelete(comment)))
				.toList(), cursor, canWrite);
	}

	@Override
	public Publication publish(Access access, UUID requestId, String input) {
		// Un invitado puede vincularse mientras se elige el bloqueo. Se vuelve a empezar antes de escribir.
		try {
			return publishUnderAccountLock(access, requestId, input);
		} catch (WallAccountChanged changed) {
			return publishUnderAccountLock(access, requestId, input);
		}
	}

	private Publication publishUnderAccountLock(Access access, UUID requestId, String input) {
		var link = authorize(access).link();
		java.util.function.Supplier<Publication> transaction = () -> consistency.write(() -> {
			var current = authorize(access);
			if (!Objects.equals(link, current.link())) { throw new WallAccountChanged(); }
			requireAccountWrite(access, current);
			return publish(current, requestId, input);
		});
		return link == null ? transaction.get() : accounts.withAccountLock(link.userId(), transaction);
	}

	private Publication publish(Wall wall, UUID requestId, String input) {
		var policy = wall.policy();
		policy.requireWrite();
		String text = EventComment.normalizeText(input);
		if (!events.fenceDependentWrite(wall.event())) { throw new EventConcurrentModificationException(); }
		var prior = comments.findRequest(wall.eventId(), policy.actor(), requestId);
		if (prior.isPresent()) { return replay(prior.get(), text, policy); }

		var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		long bucket = EventCommentPolicy.postingBucket(now);
		if (comments.hasPostingBucket(wall.eventId(), policy.actor(), bucket)) {
			throw new EventCommentException(COMMENT_RATE_LIMIT, EventCommentPolicy.retryAfterSeconds(now));
		}
		var comment = new EventComment(UUID.randomUUID().toString(), wall.eventId(), policy.actor(), text, now);
		comments.insert(comment, requestId, bucket);
		return new Publication(view(comment, policy), true);
	}

	@Override
	public void delete(Access access, String commentId) {
		var wall = authorize(access);
		write(access, wall, current -> {
			current.policy().requireWrite();
			if (!comments.delete(current.eventId(), commentId, current.policy().actor())) {
				throw new EventCommentException(NOT_FOUND);
			}
			return null;
		});
	}

	private <T> T write(Access access, Wall wall, Function<Wall, T> operation) {
		if (wall.link() == null) { return operation.apply(wall); }
		return accounts.withAccountLock(wall.link().userId(), () -> {
			var current = access instanceof Participation ? authorize(access) : wall;
			requireAccountWrite(access, current);
			return operation.apply(current);
		});
	}

	private void requireAccountWrite(Access access, Wall wall) {
		if (!accountAllowsWrite(access, wall.link())) {
			throw new GuestIdentityConflictException(GuestIdentityConflictException.Reason.AUTHENTICATION_REQUIRED);
		}
	}

	private boolean accountAllowsWrite(Access access, GuestAccountLink link) {
		if (link == null) { return true; }
		if (access instanceof Participation) { return true; }
		var invitation = (Invitation) access;
		if (invitation.sessionUserId() != null && !link.userId().equals(invitation.sessionUserId())) { return false; }
		return accounts.findByEmail(link.identityEmail()).filter(account -> link.equals(account.link()))
				.map(account -> !account.active() || link.userId().equals(invitation.sessionUserId())).orElse(false);
	}

	private Publication replay(EventCommentRepositoryPort.Stored previous, String text, EventCommentPolicy policy) {
		var existing = previous.comment().orElseThrow(() -> new EventCommentException(COMMENT_DELETED));
		if (!existing.text().equals(text)) { throw new EventCommentException(COMMENT_IDEMPOTENCY_CONFLICT); }
		return new Publication(view(existing, policy), false);
	}

	private View view(EventComment comment, EventCommentPolicy policy) {
		return new View(comment, policy.canDelete(comment));
	}

	private Wall authorize(Access access) {
		return switch (access) {
			case Host host -> {
				var event = events.findById(host.eventId()).filter(candidate -> candidate.getHostId().equals(host.userId()))
						.orElseThrow(() -> new EventCommentException(NOT_FOUND));
				yield new Wall(event, new EventCommentPolicy(event.getStatus(),
						new EventComment.Author(EventComment.AuthorType.HOST, host.userId(), host.name())), null);
			}
			case Invitation invitation -> {
				var event = events.findByGuestToken(invitation.token())
						.filter(candidate -> EventCommentPolicy.guestMayAccess(candidate.getStatus()))
						.orElseThrow(InvitationNotFoundException::new);
				var guest = event.getGuests().stream().filter(candidate -> candidate.getToken().equals(invitation.token()))
						.findFirst().orElseThrow(InvitationNotFoundException::new);
				yield guestWall(event, guest);
			}
			case Participation participation -> {
				var part = GuestParticipation.find(events, participation.eventId(), participation.userId());
				yield guestWall(part.event(), part.guest());
			}
		};
	}

	private Wall guestWall(Event event, Guest guest) {
		return new Wall(event, new EventCommentPolicy(event.getStatus(),
				new EventComment.Author(EventComment.AuthorType.GUEST, guest.getId(), guest.getName())), guest.getAccountLink());
	}

	private record Wall(Event event, EventCommentPolicy policy, GuestAccountLink link) {
		String eventId() { return event.getId(); }
	}

	private static final class WallAccountChanged extends RuntimeException {}
}

package com.gtog.event.application;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.model.EventCommentException;
import com.gtog.event.domain.model.EventCommentPolicy;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.port.in.EventWallUseCase;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort.Position;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import org.springframework.stereotype.Service;

import static com.gtog.event.domain.model.EventCommentException.Reason.*;

@Service
public class EventWallService implements EventWallUseCase {
	private final EventRepositoryPort events;
	private final EventCommentRepositoryPort comments;
	private final Clock clock;

	public EventWallService(EventRepositoryPort events, EventCommentRepositoryPort comments, Clock clock) {
		this.events = events;
		this.comments = comments;
		this.clock = clock;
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
		return new Page(visible.stream().map(comment -> view(comment, wall.policy())).toList(), cursor, wall.policy().canPost());
	}

	@Override
	public Publication publish(Access access, UUID requestId, String input) {
		var wall = authorize(access);
		var policy = wall.policy();
		policy.requireWrite();
		String text = EventComment.normalizeText(input);
		var prior = comments.findRequest(wall.eventId(), policy.actor(), requestId);
		if (prior.isPresent()) { return replay(prior.get(), text, policy); }

		var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		var comment = new EventComment(UUID.randomUUID().toString(), wall.eventId(), policy.actor(), text, now);
		long bucket = EventCommentPolicy.postingBucket(now);
		if (comments.insert(comment, requestId, bucket)) { return new Publication(view(comment, policy), true); }

		var concurrent = comments.findRequest(wall.eventId(), policy.actor(), requestId);
		if (concurrent.isPresent()) { return replay(concurrent.get(), text, policy); }
		if (comments.hasPostingBucket(wall.eventId(), policy.actor(), bucket)) {
			throw new EventCommentException(COMMENT_RATE_LIMIT, EventCommentPolicy.retryAfterSeconds(now));
		}
		throw new IllegalStateException("Unexpected event comment insert conflict");
	}

	@Override
	public void delete(Access access, String commentId) {
		var wall = authorize(access);
		wall.policy().requireWrite();
		if (!comments.delete(wall.eventId(), commentId, wall.policy().actor())) {
			throw new EventCommentException(NOT_FOUND);
		}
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
				yield new Wall(event.getId(), new EventCommentPolicy(event.getStatus(),
						new EventComment.Author(EventComment.AuthorType.HOST, host.userId(), host.name())));
			}
			case Invitation invitation -> {
				var event = events.findByGuestToken(invitation.token())
						.filter(candidate -> EventCommentPolicy.guestMayAccess(candidate.getStatus()))
						.orElseThrow(InvitationNotFoundException::new);
				var guest = event.getGuests().stream().filter(candidate -> candidate.getToken().equals(invitation.token()))
						.findFirst().orElseThrow(InvitationNotFoundException::new);
				yield new Wall(event.getId(), new EventCommentPolicy(event.getStatus(),
						new EventComment.Author(EventComment.AuthorType.GUEST, guest.getId(), guest.getName())));
			}
		};
	}

	private record Wall(String eventId, EventCommentPolicy policy) {}
}

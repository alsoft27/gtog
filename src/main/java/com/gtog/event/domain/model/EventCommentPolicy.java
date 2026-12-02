package com.gtog.event.domain.model;

import java.time.Instant;

import static com.gtog.event.domain.model.EventCommentException.Reason.WALL_READ_ONLY;

public record EventCommentPolicy(EventStatus status, EventComment.Author actor) {
	private static final int POST_INTERVAL_SECONDS = 10;

	public static boolean guestMayAccess(EventStatus status) { return status != EventStatus.DRAFT; }

	public boolean canPost() {
		return status != EventStatus.CANCELLED
				&& (actor.type() == EventComment.AuthorType.HOST || guestMayAccess(status));
	}

	public void requireWrite() {
		if (!canPost()) { throw new EventCommentException(WALL_READ_ONLY); }
	}

	public boolean canDelete(EventComment comment) {
		return canPost() && (actor.type() == EventComment.AuthorType.HOST || comment.belongsTo(actor));
	}

	public static long postingBucket(Instant now) {
		return Math.floorDiv(now.getEpochSecond(), POST_INTERVAL_SECONDS);
	}

	public static long retryAfterSeconds(Instant now) {
		return POST_INTERVAL_SECONDS - Math.floorMod(now.getEpochSecond(), POST_INTERVAL_SECONDS);
	}
}

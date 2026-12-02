package com.gtog.event.domain.model;

public class EventCommentException extends EventDomainException {
	public enum Reason {
		NOT_FOUND, WALL_READ_ONLY, INVALID_TEXT, COMMENT_IDEMPOTENCY_CONFLICT, COMMENT_DELETED, COMMENT_RATE_LIMIT
	}

	private final Reason reason;
	private final long retryAfter;

	public EventCommentException(Reason reason) { this(reason, 0); }

	public EventCommentException(Reason reason, long retryAfter) {
		super(reason.name());
		this.reason = reason;
		this.retryAfter = retryAfter;
	}

	public Reason reason() { return reason; }
	public long retryAfter() { return retryAfter; }
}

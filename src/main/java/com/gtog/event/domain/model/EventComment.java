package com.gtog.event.domain.model;

import java.time.Instant;

public record EventComment(String id, String eventId, Author author, String text, Instant createdAt) {
	public enum AuthorType { HOST, GUEST }
	public record Author(AuthorType type, String id, String name) {}

	public static String normalizeText(String input) {
		if (input == null) {
			throw new EventCommentException(EventCommentException.Reason.INVALID_TEXT);
		}
		String value = input.replace("\r\n", "\n").replace('\r', '\n');
		int start = 0;
		int end = value.length();
		while (start < end && isSpace(value.codePointAt(start))) { start += Character.charCount(value.codePointAt(start)); }
		while (start < end && isSpace(value.codePointBefore(end))) { end -= Character.charCount(value.codePointBefore(end)); }
		String text = value.substring(start, end);
		if (text.isEmpty() || text.codePointCount(0, text.length()) > 500
				|| value.codePoints().anyMatch(cp -> cp != '\n' && cp != '\t' && Character.isISOControl(cp)
						|| cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE)) {
			throw new EventCommentException(EventCommentException.Reason.INVALID_TEXT);
		}
		return text;
	}

	private static boolean isSpace(int cp) { return Character.isWhitespace(cp) || Character.isSpaceChar(cp); }

	public boolean belongsTo(Author requester) {
		return author.type() == requester.type() && author.id().equals(requester.id());
	}

	@Override public String toString() { return "EventComment[redacted]"; }
}

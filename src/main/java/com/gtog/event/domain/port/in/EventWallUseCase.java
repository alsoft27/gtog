package com.gtog.event.domain.port.in;

import java.util.List;
import java.util.UUID;
import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort.Position;

public interface EventWallUseCase {
	sealed interface Access permits Host, Invitation, Participation {}
	record Host(String eventId, String userId, String name) implements Access {
		@Override public String toString() { return "Host[redacted]"; }
	}
	record Invitation(String token, String sessionUserId) implements Access {
		public Invitation(String token) { this(token, null); }
		@Override public String toString() { return "Invitation[redacted]"; }
	}
	record Participation(String eventId, String userId) implements Access {}
	record View(EventComment comment, boolean canDelete) {}
	record Page(List<View> items, Position nextCursor, boolean canPost) {}
	record Publication(View view, boolean created) {}

	Page list(Access access, Position before, int limit);
	Publication publish(Access access, UUID requestId, String text);
	void delete(Access access, String commentId);
}

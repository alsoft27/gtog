package com.gtog.event.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.gtog.event.domain.model.EventComment;
import com.gtog.event.domain.model.EventCommentException;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.model.InvitationStatus;
import com.gtog.event.domain.port.in.EventWallUseCase.Host;
import com.gtog.event.domain.port.in.EventWallUseCase.Invitation;
import com.gtog.event.domain.port.out.EventCommentRepositoryPort;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static com.gtog.event.InvitationTestFixtures.event;
import static com.gtog.event.InvitationTestFixtures.guest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventWallServiceTest {
	@Mock private EventRepositoryPort events;
	@Mock private EventCommentRepositoryPort comments;
	private EventWallService wall;

	@BeforeEach
	void setUp() {
		wall = new EventWallService(events, comments, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), org.mockito.Mockito.mock(com.gtog.event.domain.port.out.ParticipantAccountWritePort.class), DirectEventConsistency.INSTANCE);
	}

	@Test
	void rejectsAHostWhoDoesNotOwnTheEventBeforeReadingItsComments() {
		when(events.findById("event-id")).thenReturn(Optional.of(event(EventStatus.PUBLISHED, null)));
		assertThatThrownBy(() -> wall.list(new Host("event-id", "other-host", "Otra persona"), null, 20))
				.isInstanceOf(EventCommentException.class);
		verifyNoInteractions(comments);
	}

	@Test
	void rejectingADraftInvitationDoesNotReadOrWriteComments() {
		var invited = guest(101, InvitationStatus.NOT_SENT, null);
		when(events.findByGuestToken(invited.getToken())).thenReturn(Optional.of(event(EventStatus.DRAFT, null, invited)));
		assertThatThrownBy(() -> wall.publish(new Invitation(invited.getToken()), UUID.randomUUID(), "No"))
				.isInstanceOf(InvitationNotFoundException.class);
		verifyNoInteractions(comments);
	}

	@Test
	void anIdenticalRetryUsesTheIdentityFromTheInvitationAndReturnsTheOriginalPublication() {
		var invited = guest(101, InvitationStatus.NOT_SENT, null);
		var author = new EventComment.Author(EventComment.AuthorType.GUEST, invited.getId(), invited.getName());
		var key = UUID.randomUUID();
		var previous = new EventComment("saved", "event-id", author, "mensaje", Instant.EPOCH);
		when(events.findByGuestToken(invited.getToken())).thenReturn(Optional.of(event(EventStatus.PUBLISHED, null, invited)));
		when(events.fenceDependentWrite(org.mockito.ArgumentMatchers.any())).thenReturn(true);
		when(comments.findRequest("event-id", author, key)).thenReturn(Optional.of(new EventCommentRepositoryPort.Stored(Optional.of(previous))));
		var replay = wall.publish(new Invitation(invited.getToken()), key, " mensaje ");
		assertThat(replay.created()).isFalse();
		assertThat(replay.view().comment()).isEqualTo(previous);
		assertThat(replay.view().canDelete()).isTrue();
	}
}

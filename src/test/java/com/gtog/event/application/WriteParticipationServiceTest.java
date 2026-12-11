package com.gtog.event.application;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventStatus;
import com.gtog.event.domain.model.InvitationNotFoundException;
import com.gtog.event.domain.port.in.WriteParticipationUseCase;
import com.gtog.event.domain.model.GuestIdentityPolicy;
import com.gtog.event.domain.port.out.EventRepositoryPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import static com.gtog.event.InvitationTestFixtures.NOW;
import static com.gtog.event.ResponseTestFixtures.responseEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class WriteParticipationServiceTest {
	@Mock private EventRepositoryPort events;
	@Mock private GuestResponseRepositoryPort responses;
	private WriteParticipationService service;
	private final WriteParticipationUseCase.Command command = command("secret-token", List.of("yes-id"));

	@BeforeEach
	void setUp() { service = new WriteParticipationService(events, null, responses, null, null, mock(com.gtog.event.domain.port.out.ParticipantAccountWritePort.class), DirectEventConsistency.INSTANCE, Clock.fixed(NOW, ZoneOffset.UTC), null); }

	@Test
	void unknownTokenDoesNotWrite() {
		assertThatThrownBy(() -> service.write(command)).isInstanceOf(InvitationNotFoundException.class);
		verifyNoInteractions(responses);
	}

	@Test
	void draftIsIndistinguishableFromUnknownAndDoesNotWrite() {
		when(events.findByGuestToken(command.access().individualToken())).thenReturn(Optional.of(responseEvent(EventStatus.DRAFT, false, null)));
		assertThatThrownBy(() -> service.write(command)).isInstanceOf(InvitationNotFoundException.class).hasMessage("Invitation not found");
		verifyNoInteractions(responses);
	}

	@Test
	void insertsWithoutCheckingExistenceWhenChangesAreDisabled() {
		Event event = responseEvent(EventStatus.PUBLISHED, false, null);
		var cmd = commandFor(event);
		when(events.findByGuestToken(cmd.access().individualToken())).thenReturn(Optional.of(event));
		when(events.fenceDependentWrite(event)).thenReturn(true);
		when(responses.insert(any())).thenAnswer(invocation -> invocation.getArgument(0));
		var view = service.write(cmd).invitation();
		assertThat(view.myResponse().answeredAt()).isEqualTo(NOW);
		assertThat(view.myResponse().responseOptionIds()).containsExactly("yes-id", "no-id");
		verify(responses).insert(any());
		verify(responses, never()).find(any(), any());
		verify(responses, never()).upsert(any());
		verify(events, never()).updateExisting(any());
	}

	@Test
	void upsertsWithoutCheckingExistenceWhenChangesAreEnabled() {
		Event event = responseEvent(EventStatus.PUBLISHED, true, null);
		var cmd = commandFor(event);
		when(events.findByGuestToken(cmd.access().individualToken())).thenReturn(Optional.of(event));
		when(events.fenceDependentWrite(event)).thenReturn(true);
		when(responses.upsert(any())).thenAnswer(invocation -> invocation.getArgument(0));
		var view = service.write(cmd).invitation();
		assertThat(view.canChangeResponse()).isTrue();
		assertThat(view.myResponse().responseOptionIds()).containsExactly("yes-id", "no-id");
		verify(responses).upsert(any());
		verify(responses, never()).find(any(), any());
		verify(responses, never()).insert(any());
	}

	private WriteParticipationUseCase.Command commandFor(Event event) {
		return command(event.getGuests().getFirst().getToken(), List.of("yes-id", "no-id"));
	}

	private static WriteParticipationUseCase.Command command(String token, List<String> options) {
		return new WriteParticipationUseCase.Command(new GuestIdentityPolicy.Access(token, null, null), null,
				null, null, null, new WriteParticipationUseCase.Selection.FixedDate(null, options, false));
	}

}

package com.gtog.user.application;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import com.gtog.user.domain.model.*;
import com.gtog.user.domain.port.out.*;
import static com.gtog.event.InvitationTestFixtures.NOW;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class VerificationEmailServiceTest {
	private final com.gtog.shared.operational.OperationalMailControl operationalMail =
			mock(com.gtog.shared.operational.OperationalMailControl.class);

	@org.junit.jupiter.api.BeforeEach
	void allowOperationalMail() {
		lenient().when(operationalMail.runJob(any(), any())).thenAnswer(call -> {
			call.getArgument(1, Runnable.class).run();
			return true;
		});
		lenient().when(operationalMail.allowRecipient(any())).thenReturn(true);
	}

	private final UserRepositoryPort users = mock(UserRepositoryPort.class);
	private final AuthMailQuotaPort quota = mock(AuthMailQuotaPort.class);
	private final AuthTokenGeneratorPort generator = mock(AuthTokenGeneratorPort.class);
	private final AuthEmailSenderPort sender = mock(AuthEmailSenderPort.class);
	private VerificationEmailService service(Executor executor) {
		return new VerificationEmailService(users, quota, generator, sender, new VerificationEmailComposer("https://public.example", "/verify-email"),
				new AuthMailPolicy(Duration.ofMinutes(5), 5), Duration.ofHours(26).plusMinutes(15), Clock.fixed(NOW, ZoneOffset.UTC), executor, operationalMail);
	}
	@Test void allLookupReservationTokenAndSendingWorkWaitsForTheExecutor() {
		var jobs = new ArrayList<Runnable>(); var service = service(jobs::add); service.resend("private@example.com");
		verifyNoInteractions(users, quota, generator, sender); assertThat(jobs).hasSize(1);
		when(users.findByEmail("private@example.com")).thenReturn(Optional.of(User.reconstitute("user", "Private Name", "private@example.com", Password.fromHash("hash"), "UTC")));
		when(quota.reserveVerification(eq("user"), eq(NOW), any())).thenReturn(true);
		when(generator.generate()).thenReturn("A".repeat(43));
		when(users.storeVerificationToken(anyString(), anyString(), any())).thenReturn(true); when(sender.send(any())).thenReturn(true);
		jobs.getFirst().run();
		verify(users).storeVerificationToken("user", AuthToken.hash("A".repeat(43)), NOW.plus(Duration.ofHours(26).plusMinutes(15)));
		verify(sender).send(argThat(email -> email.body().contains("#token=" + "A".repeat(43)) && email.body().contains("1 día, 2 horas, 15 minutos") && !email.body().contains("Private Name") && !email.body().contains("private@example.com")));
	}
	@Test void saturationIsWarnedWithoutEchoingItsMessageOrDoingLookup(CapturedOutput output) {
		String privateValue = "private@example.com";
		service(task -> { throw new RejectedExecutionException(privateValue); }).resend("private@example.com");
		verifyNoInteractions(users, quota, generator, sender);
		assertThat(output.getAll()).contains("WARN", "AUTH_MAIL_EXECUTOR_SATURATED", RejectedExecutionException.class.getName(), "correlationId=").doesNotContain(privateValue);
	}
	@Test void aVerifiedAccountDoesNotReserveOrEmit() {
		when(users.findByEmail("host@example.com")).thenReturn(Optional.of(User.reconstitute("user", "Name", "host@example.com", Password.fromHash("hash"), "UTC", 0, null, true, 0, null, null)));
		service(Runnable::run).resend("host@example.com"); verifyNoInteractions(quota, generator, sender);
	}

	@Test void dropsQueuedWorkBeforeAnyLookupWhenMailIsDisabled() {
		var jobs = new java.util.ArrayList<Runnable>();
		service(jobs::add).resend("pending@example.com");
		doReturn(false).when(operationalMail).runJob(any(), any());
		jobs.getFirst().run();
		verifyNoInteractions(users, quota, generator, sender);
	}
}

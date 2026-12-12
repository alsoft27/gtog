package com.gtog.event.infrastructure.out.mail;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.gtog.event.domain.model.AutomaticInvitationJob;
import com.gtog.event.domain.model.InvitationSendStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class AutomaticInvitationQueueTest {
	private static final String JOBS = "gtog.invitations.automatic.jobs";
	private static final String RECIPIENTS = "gtog.invitations.automatic.recipients";
	private static final String EMAIL = "private@example.com";

	@Test
	void boundsTheQueueAndRecordsOutcomesWithoutUsingTheSubmittingThread(CapturedOutput output) throws Exception {
		var started = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var thread = new AtomicReference<Thread>();
		var metrics = new SimpleMeterRegistry();
		var queue = new AutomaticInvitationQueue((job, outcome) -> {
			thread.set(Thread.currentThread());
			started.countDown();
			try {
				if (!release.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException(); }
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
			outcome.accept(InvitationSendStatus.SENT);
			outcome.accept(InvitationSendStatus.SKIPPED);
			outcome.accept(InvitationSendStatus.FAILED);
		}, metrics, 1, 1, 10);
		try {
			queue.submit(job());
			assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
			queue.submit(job());
			queue.submit(job());
			assertThat(thread.get()).isNotSameAs(Thread.currentThread());
			assertThat(metrics.get("gtog.invitations.automatic.queue.size").gauge().value()).isEqualTo(1);
			assertThat(metrics.get(JOBS).tag("outcome", "accepted").counter().count()).isEqualTo(2);
			assertThat(metrics.get(JOBS).tag("outcome", "rejected").counter().count()).isEqualTo(1);
			assertThat(output).contains("AUTOMATIC_INVITATIONS_REJECTED").doesNotContain(EMAIL);
		} finally {
			release.countDown();
			queue.shutdown();
		}
		assertThat(metrics.get(RECIPIENTS).tag("outcome", "processed").counter().count()).isEqualTo(6);
		for (String outcome : List.of("smtp_accepted", "skipped", "failed")) {
			assertThat(metrics.get(RECIPIENTS).tag("outcome", outcome).counter().count()).isEqualTo(2);
		}
		assertThat(metrics.get("gtog.invitations.automatic.queue.size").gauge().value()).isZero();
	}

	@Test
	void sanitizesUnexpectedJobFailuresAndDoesNotRetry(CapturedOutput output) {
		var metrics = new SimpleMeterRegistry();
		var queue = new AutomaticInvitationQueue((job, outcome) -> {
			outcome.accept(InvitationSendStatus.SENT);
			throw new IllegalStateException(EMAIL);
		}, metrics, 1, 1, 10);
		queue.submit(job());
		queue.shutdown();
		assertThat(metrics.get(JOBS).tag("outcome", "failed").counter().count()).isEqualTo(1);
		assertThat(metrics.get(RECIPIENTS).tag("outcome", "smtp_accepted").counter().count()).isEqualTo(1);
		assertThat(output).contains("AUTOMATIC_INVITATIONS_FAILED").doesNotContain(EMAIL);
	}

	private AutomaticInvitationJob job() {
		return new AutomaticInvitationJob("host", "event", List.of(new AutomaticInvitationJob.Recipient("guest", EMAIL)));
	}
}

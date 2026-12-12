package com.gtog.event.infrastructure.out.mail;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.util.CustomizableThreadCreator;

import com.gtog.event.domain.model.AutomaticInvitationJob;
import com.gtog.event.domain.model.InvitationSendStatus;
import com.gtog.event.domain.port.in.SendAutomaticInvitationsUseCase;
import com.gtog.event.domain.port.out.AutomaticInvitationQueuePort;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;

@Component
@Profile("!test | automatic-invitations-test")
public class AutomaticInvitationQueue implements AutomaticInvitationQueuePort {

	private static final Logger LOG = LoggerFactory.getLogger(AutomaticInvitationQueue.class);
	private final SendAutomaticInvitationsUseCase invitations;
	private final ThreadPoolExecutor executor;
	private final int shutdownSeconds;
	private final Counter accepted;
	private final Counter rejected;
	private final Counter failedJobs;
	private final Counter processed;
	private final Counter smtpAccepted;
	private final Counter skipped;
	private final Counter failed;

	public AutomaticInvitationQueue(SendAutomaticInvitationsUseCase invitations, MeterRegistry metrics,
			@Value("${app.invitations.automatic.threads}") int threads,
			@Value("${app.invitations.automatic.queue-capacity}") int queueCapacity,
			@Value("${app.invitations.automatic.shutdown-seconds}") int shutdownSeconds) {
		if (shutdownSeconds < 0) { throw new IllegalArgumentException("Invalid invitation shutdown timeout"); }
		this.invitations = invitations;
		this.shutdownSeconds = shutdownSeconds;
		var threadCreator = new CustomizableThreadCreator("invitation-mail-");
		threadCreator.setDaemon(true);
		this.executor = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS,
				new ArrayBlockingQueue<>(queueCapacity), threadCreator::createThread, new ThreadPoolExecutor.AbortPolicy());
		accepted = metrics.counter("gtog.invitations.automatic.jobs", "outcome", "accepted");
		rejected = metrics.counter("gtog.invitations.automatic.jobs", "outcome", "rejected");
		failedJobs = metrics.counter("gtog.invitations.automatic.jobs", "outcome", "failed");
		processed = metrics.counter("gtog.invitations.automatic.recipients", "outcome", "processed");
		smtpAccepted = metrics.counter("gtog.invitations.automatic.recipients", "outcome", "smtp_accepted");
		skipped = metrics.counter("gtog.invitations.automatic.recipients", "outcome", "skipped");
		failed = metrics.counter("gtog.invitations.automatic.recipients", "outcome", "failed");
		Gauge.builder("gtog.invitations.automatic.queue.size", executor, pool -> pool.getQueue().size()).register(metrics);
	}

	@Override
	public void submit(AutomaticInvitationJob job) {
		try {
			executor.execute(() -> process(job));
			accepted.increment();
		} catch (RejectedExecutionException exception) {
			rejected.increment();
			LOG.warn("AUTOMATIC_INVITATIONS_REJECTED recipients={} correlationId={}", job.recipients().size(), UUID.randomUUID());
		}
	}

	private void process(AutomaticInvitationJob job) {
		try {
			invitations.sendAutomatically(job, this::recordOutcome);
		} catch (RuntimeException exception) {
			failedJobs.increment();
			LOG.error("AUTOMATIC_INVITATIONS_FAILED exceptionType={} correlationId={}", exception.getClass().getName(), UUID.randomUUID());
		}
	}

	private void recordOutcome(InvitationSendStatus status) {
		processed.increment();
		switch (status) {
			case SENT -> smtpAccepted.increment();
			case SKIPPED -> skipped.increment();
			case FAILED -> failed.increment();
		}
	}

	@PreDestroy
	void shutdown() {
		executor.shutdown();
		try {
			if (executor.awaitTermination(shutdownSeconds, TimeUnit.SECONDS)) { return; }
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
		int abandoned = executor.shutdownNow().size();
		LOG.warn("AUTOMATIC_INVITATIONS_SHUTDOWN queuedJobsAbandoned={}", abandoned);
	}
}

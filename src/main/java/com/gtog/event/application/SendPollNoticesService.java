package com.gtog.event.application;

import static com.gtog.shared.operational.Operation.POLL_NOTICES;

import com.gtog.shared.operational.OperationalMailControl;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gtog.event.domain.model.DatePollSchedule;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.PollNoticeReason;
import com.gtog.event.domain.port.in.SendPollNoticesUseCase;
import com.gtog.event.domain.port.out.EmailSenderPort;
import com.gtog.event.domain.port.out.GuestResponseRepositoryPort;
import com.gtog.event.domain.port.out.PollNoticeRecipientPort;
import com.gtog.event.domain.port.out.PollNoticeRepositoryPort;

@Service
public class SendPollNoticesService implements SendPollNoticesUseCase {
	private static final Logger log = LoggerFactory.getLogger(SendPollNoticesService.class);
	private final PollNoticeRepositoryPort polls;
	private final GuestResponseRepositoryPort responses;
	private final PollNoticeRecipientPort recipients;
	private final EmailSenderPort sender;
	private final PollNoticeEmailComposer composer;
	private final Clock clock;
	private final OperationalMailControl operationalMail;

	public SendPollNoticesService(PollNoticeRepositoryPort polls, GuestResponseRepositoryPort responses,
			PollNoticeRecipientPort recipients, EmailSenderPort sender, PollNoticeEmailComposer composer, Clock clock, OperationalMailControl operationalMail) {
		this.polls = polls;
		this.responses = responses;
		this.recipients = recipients;
		this.sender = sender;
		this.composer = composer;
		this.clock = clock;
		this.operationalMail = operationalMail;
	}

	@Override
	public void sendDueNotices() {
		operationalMail.runJob(POLL_NOTICES, this::scan);
	}

	private void scan() {
		try (var events = polls.findUnclaimedPublishedPolls()) {
			events.forEach(this::process);
		}
	}

	private void process(Event event) {
		try {
			var poll = (DatePollSchedule) event.getSchedule();
			var reason = PollNoticeReason.resolve(event, clock.instant(),
					() -> responses.findAvailabilityTokens(event.getId(), poll.pollRevision()));
			if (reason.isEmpty()) { return; }
			var recipient = recipients.findVerifiedEmail(event.getHostId());
			if (recipient.isEmpty() || !operationalMail.allowRecipient(POLL_NOTICES) || !polls.claim(event.getId(), event.getVersion(), poll.pollRevision())) { return; }
			var result = sender.send(composer.compose(recipient.get(), event.getId(), event.getTitle(), reason.get()));
			if (!result.accepted()) {
				log.warn("POLL_NOTICE_SEND_FAILED code={}", result.code());
			}
		} catch (RuntimeException failure) {
			// SMTP puede haber aceptado el mensaje antes del fallo. La reclamación no se libera.
			log.warn("POLL_NOTICE_PROCESS_FAILED failureType={}", failure.getClass().getSimpleName());
		}
	}

}

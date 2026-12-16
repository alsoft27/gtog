package com.gtog.user.application;

import static com.gtog.shared.operational.Operation.VERIFICATION_EMAIL;

import com.gtog.shared.operational.OperationalMailControl;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.gtog.user.domain.model.*;
import com.gtog.user.domain.port.in.ResendVerificationUseCase;
import com.gtog.user.domain.port.out.*;

@Service
public class VerificationEmailService implements ResendVerificationUseCase {
	private static final Logger LOG = LoggerFactory.getLogger(VerificationEmailService.class);
	private final UserRepositoryPort users;
	private final AuthMailQuotaPort quota;
	private final AuthTokenGeneratorPort generator;
	private final AuthEmailSenderPort sender;
	private final VerificationEmailComposer composer;
	private final AuthMailPolicy policy;
	private final Duration ttl;
	private final Clock clock;
	private final Executor executor;
	private final OperationalMailControl operationalMail;
	public VerificationEmailService(UserRepositoryPort users, AuthMailQuotaPort quota,
			AuthTokenGeneratorPort generator, AuthEmailSenderPort sender, VerificationEmailComposer composer, AuthMailPolicy policy,
			@Value("${app.auth.verification-ttl:PT24H}") Duration ttl, Clock clock, @Qualifier("authMailExecutor") Executor executor,
			OperationalMailControl operationalMail) {
		this.users = users; this.quota = quota; this.generator = generator; this.sender = sender;
		this.composer = composer; this.policy = policy; this.ttl = ttl; this.clock = clock; this.executor = executor; this.operationalMail = operationalMail;
	}
	@Override public void resend(String rawEmail) {
		String email = User.normalizeEmail(rawEmail);
		try { executor.execute(() -> process(email)); }
		catch (RejectedExecutionException exception) {
			LOG.warn("AUTH_MAIL_EXECUTOR_SATURATED exceptionType={} correlationId={}", exception.getClass().getName(), UUID.randomUUID());
		}
	}
	private void process(String email) {
		try {
			operationalMail.runJob(VERIFICATION_EMAIL, () -> send(email));
		} catch (RuntimeException exception) {
			LOG.error("AUTH_MAIL_SEND_FAILED exceptionType={} correlationId={}", exception.getClass().getSimpleName(), UUID.randomUUID());
		}
	}

	private void send(String email) {
		var user = users.findByEmail(email).orElse(null);
		if (user == null || user.isEmailVerified()) { return; }
		if (!operationalMail.allowRecipient(VERIFICATION_EMAIL)) { return; }
		var now = clock.instant();
		if (!quota.reserveVerification(user.getId(), now, policy)) { return; }
		String raw = generator.generate();
		if (!users.storeVerificationToken(user.getId(), AuthToken.hash(raw), now.plus(ttl))) { return; }
		if (!sender.send(composer.compose(user.getEmail(), raw, ttl))) { throw new AuthMailDeliveryException(); }
	}
	private static final class AuthMailDeliveryException extends RuntimeException {}
}

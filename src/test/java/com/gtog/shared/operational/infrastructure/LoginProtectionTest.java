package com.gtog.shared.operational.infrastructure;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static com.gtog.shared.operational.infrastructure.LoginProtection.Result.*;
import static org.assertj.core.api.Assertions.*;

class LoginProtectionTest {
	private final AtomicLong seconds = new AtomicLong();
	private final LoginProtection login = new LoginProtection(seconds::get, 300, 60, 5, 4, 4096);

	@Test
	void normalizesIdentifiersAndDoesNotExtendPausesOrCountTechnicalErrors() {
		for (int index = 0; index < 12; index++) { login.acquire("example@example.invalid").finish(TECHNICAL_ERROR); }
		for (int index = 0; index < 5; index++) { login.acquire("Example@EXAMPLE.invalid ").finish(INVALID_CREDENTIALS); }
		assertThatThrownBy(() -> login.acquire("example@example.invalid"))
				.isInstanceOfSatisfying(OperationalRejection.class, failure -> assertThat(failure.retryAfter()).isEqualTo(60));
		login.acquire("independent@example.invalid").finish(SUCCESS);
		seconds.set(59);
		assertThatThrownBy(() -> login.acquire("example@example.invalid"))
				.isInstanceOfSatisfying(OperationalRejection.class, failure -> assertThat(failure.retryAfter()).isEqualTo(1));
		seconds.set(60);
		login.acquire("example@example.invalid").finish(SUCCESS);
	}

	@Test
	void reservesRemainingIndividualFailureSlotAndExpiresOldFailures() {
		for (int index = 0; index < 4; index++) { login.acquire("example@example.invalid").finish(INVALID_CREDENTIALS); }
		var last = login.acquire("example@example.invalid");
		assertThatThrownBy(() -> login.acquire("example@example.invalid")).isInstanceOf(OperationalRejection.class);
		last.finish(TECHNICAL_ERROR);
		seconds.set(300);
		var first = login.acquire("example@example.invalid");
		var second = login.acquire("example@example.invalid");
		first.finish(INVALID_CREDENTIALS);
		second.finish(SUCCESS);
	}

	@Test
	void limitsConcurrentVerificationAcrossIdentifiersAndRecoversPermits() throws Exception {
		var start = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(8)) {
			var attempts = new ArrayList<java.util.concurrent.Future<LoginProtection.Permit>>();
			for (int index = 0; index < 8; index++) {
				var identifier = "fixture-" + index;
				attempts.add(pool.submit(() -> {
					if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException(); }
					try { return login.acquire(identifier); }
					catch (OperationalRejection denied) { return null; }
				}));
			}
			start.countDown();
			var accepted = new ArrayList<LoginProtection.Permit>();
			for (var attempt : attempts) {
				var permit = attempt.get(5, TimeUnit.SECONDS);
				if (permit != null) { accepted.add(permit); }
			}
			assertThat(accepted).hasSize(4);
			accepted.forEach(permit -> permit.finish(TECHNICAL_ERROR));
			login.acquire("another-fixture").finish(SUCCESS);
		}
	}

	@Test
	void keepsExistingEntriesWhenTableIsFullAndReusesExpiredSlots() {
		var bounded = new LoginProtection(seconds::get, 300, 60, 1, 4, 1);
		bounded.acquire("first").finish(INVALID_CREDENTIALS);
		bounded.acquire("extra").finish(INVALID_CREDENTIALS);
		bounded.acquire("extra").finish(SUCCESS);
		assertThatThrownBy(() -> bounded.acquire("first")).isInstanceOf(OperationalRejection.class);
		seconds.set(60);
		bounded.acquire("extra").finish(INVALID_CREDENTIALS);
		assertThatThrownBy(() -> bounded.acquire("extra")).isInstanceOf(OperationalRejection.class);
	}
}

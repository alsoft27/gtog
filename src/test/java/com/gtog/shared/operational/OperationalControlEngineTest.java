package com.gtog.shared.operational;

import static com.gtog.shared.operational.Operation.*;
import static com.gtog.shared.operational.OperationalControlEngine.State.*;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.CRITICAL;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.ENABLED;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.NORMALIZED;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.PROTECTION_ENDED;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.PROTECTION_STARTED;
import static com.gtog.shared.operational.OperationalControlEngine.Transition.WARNING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class OperationalControlEngineTest {
	private final AtomicLong seconds = new AtomicLong();
	private final OperationalControlEngine engine = new OperationalControlEngine(true, seconds::get, Map.of());

	@Test
	void requiresExplicitProductionDocumentsForSensitiveOperations() {
		assertThat(Operation.values())
				.allSatisfy(operation -> assertThat(engine.admit(operation).status().state()).isEqualTo(UNCONFIGURED));
		var local = new OperationalControlEngine(false, seconds::get, Map.of());
		assertThat(local.admit(LOGIN).admitted()).isTrue();
		assertThat(local.admit(OUTBOUND_EMAIL).admitted()).isTrue();
	}

	@Test
	void honoursManualDisableUntilAnExplicitValidUpdate() {
		engine.update(Map.of(OUTBOUND_EMAIL, OperationalPolicy.switchOnly(false)));
		assertThat(engine.admit(OUTBOUND_EMAIL).admitted()).isFalse();
		engine.update(Map.of());
		assertThat(engine.inspect(OUTBOUND_EMAIL).state()).isEqualTo(DISABLED);
		engine.update(Map.of(OUTBOUND_EMAIL, OperationalPolicy.switchOnly(true)));
		assertThat(engine.admit(OUTBOUND_EMAIL).status().transitions()).containsExactly(ENABLED);
		var restarted = new OperationalControlEngine(true, seconds::get, Map.of());
		assertThat(restarted.inspect(OUTBOUND_EMAIL).state()).isEqualTo(UNCONFIGURED);
	}

	@Test
	void outboundSwitchTakesPrecedenceWithoutResettingIndividualPolicies() {
		engine.update(Map.of(MANUAL_INVITATIONS, policy(true, 5, 1, 2, 3),
				POLL_NOTICES, OperationalPolicy.switchOnly(false)));
		assertThat(engine.admit(MANUAL_INVITATIONS).status().state()).isEqualTo(UNCONFIGURED);
		engine.update(Map.of(OUTBOUND_EMAIL, OperationalPolicy.switchOnly(true)));
		assertThat(engine.admit(MANUAL_INVITATIONS, 2).admitted()).isTrue();
		engine.update(Map.of(OUTBOUND_EMAIL, OperationalPolicy.switchOnly(false)));
		assertThat(engine.admit(MANUAL_INVITATIONS).status().state()).isEqualTo(DISABLED);
		assertThat(engine.inspect(AUTOMATIC_INVITATIONS).state()).isEqualTo(DISABLED);
		engine.update(Map.of(OUTBOUND_EMAIL, OperationalPolicy.switchOnly(true)));
		assertThat(engine.admit(MANUAL_INVITATIONS, 2).admitted()).isFalse();
		assertThat(engine.admit(MANUAL_INVITATIONS).admitted()).isTrue();
		assertThat(engine.admit(POLL_NOTICES).status().state()).isEqualTo(DISABLED);
	}

	@Test
	void expiresBucketsExactlyAtTheWindowBoundaryAndRejectsWholeBatches() {
		engine.update(Map.of(LOGIN, policy(true, 5, 2, 4, 5)));
		assertThat(engine.admit(LOGIN, 3).admitted()).isTrue();
		seconds.set(2);
		assertThat(engine.admit(LOGIN, 2).admitted()).isTrue();
		seconds.set(4);
		var rejected = engine.admit(LOGIN, 3);
		assertThat(rejected.retryAfterSeconds()).isEqualTo(1);
		assertThat(rejected.status().admitted()).isEqualTo(5);
		seconds.set(5);
		assertThat(engine.admit(LOGIN, 3).admitted()).isTrue();
		seconds.set(7);
		assertThat(engine.inspect(LOGIN).admitted()).isEqualTo(3);
	}

	@Test
	void emitsThresholdTransitionsOnlyOnceAndReducesCapacityTemporarily() {
		var policy = new OperationalPolicy(true, true, true, new OperationalPolicy.Window(5, 2, 3, 5),
				new OperationalPolicy.Protection(2, 4));
		engine.update(Map.of(USER_REGISTRATION, policy));
		assertThat(engine.admit(USER_REGISTRATION).status().transitions()).isEmpty();
		assertThat(engine.admit(USER_REGISTRATION).status().transitions()).containsExactly(WARNING);
		var critical = engine.admit(USER_REGISTRATION);
		assertThat(critical.admitted()).isFalse();
		assertThat(critical.status().transitions()).containsExactly(PROTECTION_STARTED, CRITICAL);
		seconds.set(3);
		assertThat(engine.admit(USER_REGISTRATION).status().transitions()).isEmpty();
		seconds.set(4);
		var recovered = engine.admit(USER_REGISTRATION);
		assertThat(recovered.admitted()).isTrue();
		assertThat(recovered.status().transitions()).containsExactly(PROTECTION_ENDED);
		assertThat(engine.admit(USER_REGISTRATION).status().state()).isEqualTo(NORMAL);
		seconds.set(9);
		assertThat(engine.inspect(USER_REGISTRATION).transitions()).containsExactly(NORMALIZED);
		assertThat(engine.admit(USER_REGISTRATION, 3).status().transitions()).contains(PROTECTION_STARTED, CRITICAL);
	}

	@Test
	void recoveryDoesNotOverrideManualDisableOrResetSpentBudget() {
		var window = new OperationalPolicy.Window(5, 1, 2, 4);
		var protection = new OperationalPolicy.Protection(1, 2);
		engine.update(Map.of(LOGIN, new OperationalPolicy(true, true, true, window, protection)));
		assertThat(engine.admit(LOGIN).admitted()).isTrue();
		assertThat(engine.admit(LOGIN).status().state()).isEqualTo(PROTECTED);
		engine.update(Map.of(LOGIN, new OperationalPolicy(false, true, true, window, protection)));
		seconds.set(3);
		assertThat(engine.inspect(LOGIN).state()).isEqualTo(DISABLED);
		engine.update(Map.of(LOGIN, new OperationalPolicy(true, true, true, window, protection)));
		assertThat(engine.admit(LOGIN).status().admitted()).isEqualTo(2);
	}

	@Test
	void changingWindowAndThresholdsRetainsRecentConsumptionAndBoundsHistory() {
		engine.update(Map.of(LOGIN, policy(true, 2, 1, 2, 4)));
		engine.admit(LOGIN, 4);
		seconds.set(3);
		assertThat(engine.inspect(LOGIN).admitted()).isZero();
		engine.update(Map.of(LOGIN, policy(true, 5, 1, 2, 4)));
		assertThat(engine.admit(LOGIN).admitted()).isFalse();
		engine.update(Map.of(LOGIN, policy(true, OperationalPolicy.MAX_WINDOW_SECONDS, 1, 2, 10_000)));
		for (int time = 4; time < 1000; time++) {
			seconds.set(time);
			engine.admit(LOGIN);
		}
		assertThat(engine.inspect(LOGIN).admitted()).isEqualTo(OperationalPolicy.MAX_WINDOW_SECONDS);
	}

	@Test
	void admitsExactlyOneCallerWhenThereIsOneUnitLeft() throws Exception {
		engine.update(Map.of(LOGIN, policy(true, 10, 1, 2, 3)));
		engine.admit(LOGIN, 2);
		var ready = new CountDownLatch(8);
		var start = new CountDownLatch(1);
		try (var pool = Executors.newFixedThreadPool(8)) {
			var calls = new ArrayList<java.util.concurrent.Future<Boolean>>();
			for (int index = 0; index < 8; index++) {
				calls.add(pool.submit(() -> {
					ready.countDown();
					if (!start.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Start timed out"); }
					return engine.admit(LOGIN).admitted();
				}));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			int accepted = 0;
			for (var call : calls) { if (call.get(5, TimeUnit.SECONDS)) { accepted++; } }
			assertThat(accepted).isEqualTo(1);
		}
		assertThat(engine.inspect(LOGIN).admitted()).isEqualTo(3);
	}

	@Test
	void rejectsIncoherentLimitsAndUnboundedUnits() {
		assertThatIllegalArgumentException().isThrownBy(() -> policy(true, 901, 1, 2, 3));
		assertThatIllegalArgumentException().isThrownBy(() -> policy(true, 1, 2, 2, 3));
		assertThatIllegalArgumentException().isThrownBy(() -> policy(true, 1, 2, 3, 2));
		assertThatIllegalArgumentException().isThrownBy(() -> new OperationalPolicy(true, true, true,
				new OperationalPolicy.Window(5, 1, 2, 3), new OperationalPolicy.Protection(2, 3)));
		assertThatIllegalArgumentException().isThrownBy(() -> engine.update(Map.of(OUTBOUND_EMAIL, LOGIN.defaultPolicy())));
		assertThatIllegalArgumentException().isThrownBy(() -> engine.admit(LOGIN, 0));
	}

	@Test
	void turningOffMonitoringDoesNotTurnOffAdmissionLimits() {
		engine.update(Map.of(LOGIN, new OperationalPolicy(true, false, false,
				new OperationalPolicy.Window(5, 1, 2, 2), null)));
		assertThat(engine.admit(LOGIN, 2).admitted()).isTrue();
		var rejected = engine.admit(LOGIN);
		assertThat(rejected.admitted()).isFalse();
		assertThat(rejected.status().transitions()).isEmpty();
		assertThat(rejected.status().attempted()).isEqualTo(3);
	}

	private static OperationalPolicy policy(boolean enabled, int window, int warning, int critical, int maximum) {
		return new OperationalPolicy(enabled, true, true, new OperationalPolicy.Window(window, warning, critical, maximum), null);
	}
}

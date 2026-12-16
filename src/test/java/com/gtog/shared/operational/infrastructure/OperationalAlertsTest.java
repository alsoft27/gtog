package com.gtog.shared.operational.infrastructure;

import static com.gtog.shared.operational.Operation.LOGIN;
import static com.gtog.shared.operational.Operation.OUTBOUND_EMAIL;
import static com.gtog.shared.operational.Operation.USER_REGISTRATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalConfigurationReader;
import com.gtog.shared.operational.OperationalConfigurationReader.ReadResult;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalPolicy;
import com.gtog.shared.operational.OperationalPolicy.Protection;
import com.gtog.shared.operational.OperationalPolicy.Window;
import com.gtog.shared.operational.infrastructure.OperationalAlerts.Kind;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@ExtendWith(OutputCaptureExtension.class)
class OperationalAlertsTest {
	private final OperationalAlerts.Transport transport = mock(OperationalAlerts.Transport.class);
	private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
	private final AtomicLong seconds = new AtomicLong();
	private final OperationalAlerts alerts = new OperationalAlerts(transport, meters,
			() -> TimeUnit.SECONDS.toNanos(seconds.get()));

	@Test
	void reportsThresholdEscalationAndProtectionExpiryWithoutRepeatingWithinTheWindow() throws Exception {
		var policy = new OperationalPolicy(true, true, true, new Window(10, 2, 4, 6), new Protection(1, 5));
		var engine = new OperationalControlEngine(false, seconds::get, Map.of(USER_REGISTRATION, policy), alerts::transition);
		engine.inspect(USER_REGISTRATION);
		alerts.deliver();
		verifyNoInteractions(transport);

		engine.admit(USER_REGISTRATION, 2);
		seconds.set(5);
		engine.admit(USER_REGISTRATION, 2);
		engine.admit(USER_REGISTRATION);
		seconds.set(10);
		engine.inspect(USER_REGISTRATION);
		seconds.set(15);
		engine.inspect(USER_REGISTRATION);
		engine.admit(USER_REGISTRATION, 2);
		alerts.deliver();
		assertThat(message().lines().skip(1)).containsExactly(
				"USER_REGISTRATION · Umbral de advertencia alcanzado",
				"USER_REGISTRATION · Protección automática activada",
				"USER_REGISTRATION · Umbral crítico alcanzado",
				"USER_REGISTRATION · Protección automática finalizada");
	}

	@Test
	void respectsMonitoringAndNotificationFlagsIndependently() throws Exception {
		var window = new Window(10, 2, 4, 6);
		var protection = new Protection(1, 5);
		var engine = new OperationalControlEngine(false, seconds::get, Map.of(
				USER_REGISTRATION, new OperationalPolicy(true, false, true, window, protection),
				LOGIN, new OperationalPolicy(true, true, false, window, protection)), alerts::transition);
		assertThat(engine.admit(LOGIN, 4).status().level()).isEqualTo(OperationalControlEngine.Level.CRITICAL);
		assertThat(engine.admit(USER_REGISTRATION, 4).status().level()).isEqualTo(OperationalControlEngine.Level.NORMAL);
		alerts.deliver();
		assertThat(message().lines().skip(1)).containsExactly("USER_REGISTRATION · Protección automática activada");
	}

	@Test
	void treatsInitialSettingsAsBaselineAndReportsOnlyTheChangedManualSwitch() throws Exception {
		var enabled = new OperationalPolicy(true, false, true, null, null);
		var disabled = new OperationalPolicy(false, false, true, null, null);
		var muted = OperationalPolicy.switchOnly(true);
		var reader = mock(OperationalConfigurationReader.class);
		when(reader.read()).thenReturn(snapshot(disabled), snapshot(disabled), snapshot(enabled), snapshot(enabled),
				snapshot(disabled), snapshot(muted));
		var refresh = refresh(reader, false);
		refresh.refresh();
		refresh.refresh();
		alerts.deliver();
		verifyNoInteractions(transport);
		for (int index = 0; index < 4; index++) { refresh.refresh(); }
		alerts.deliver();
		assertThat(message().lines().skip(1)).containsExactly(
				"OUTBOUND_EMAIL · Reactivación manual", "OUTBOUND_EMAIL · Suspensión manual");
	}

	@Test
	void reportsPersistentInvalidOrMissingDocumentsAndTheirRecoveryOnce() throws Exception {
		var reader = mock(OperationalConfigurationReader.class);
		var valid = Arrays.stream(Operation.values()).collect(Collectors.toMap(op -> op, Operation::defaultPolicy));
		var incomplete = new EnumMap<Operation, OperationalPolicy>(valid);
		incomplete.remove(LOGIN);
		incomplete.remove(OUTBOUND_EMAIL);
		var anomaly = new ReadResult(incomplete, Set.of(LOGIN));
		var healthy = new ReadResult(valid, Set.of());
		when(reader.read()).thenReturn(anomaly, healthy, anomaly, anomaly, anomaly, healthy, healthy);
		var refresh = refresh(reader, true);
		for (int index = 0; index < 3; index++) { refresh.refresh(); }
		alerts.deliver();
		verifyNoInteractions(transport);
		for (int index = 0; index < 4; index++) { refresh.refresh(); }
		alerts.deliver();
		assertThat(message().lines().skip(1)).containsExactly(
				"LOGIN · Configuración ausente o inválida", "OUTBOUND_EMAIL · Configuración ausente o inválida",
				"LOGIN · Configuración válida restaurada", "OUTBOUND_EMAIL · Configuración válida restaurada");
	}

	@Test
	void reportsReadOutagesOnlyAfterTwoFailuresAndSendsOneRecovery() throws Exception {
		var reader = mock(OperationalConfigurationReader.class);
		var healthy = snapshot(OUTBOUND_EMAIL.defaultPolicy());
		var failure = new IllegalStateException("detalle sensible");
		when(reader.read()).thenThrow(failure).thenReturn(healthy).thenThrow(failure, failure, failure)
				.thenReturn(healthy, healthy);
		var refresh = refresh(reader, false);
		refresh.refresh();
		refresh.refresh();
		alerts.deliver();
		verifyNoInteractions(transport);
		for (int index = 0; index < 5; index++) { refresh.refresh(); }
		alerts.deliver();
		assertThat(message().lines().skip(1)).containsExactly(
				"Lectura de controles operativos no disponible", "Lectura de controles operativos restaurada");
	}

	@Test
	void boundsAndBatchesTheQueueWhileTheTransportIsBlocked() throws Exception {
		var sending = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		when(transport.send(anyString())).thenAnswer(invocation -> {
			sending.countDown();
			assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
			return true;
		});
		alerts.offer(LOGIN, Kind.CRITICAL);
		try (var pool = Executors.newSingleThreadExecutor()) {
			var pending = pool.submit(alerts::deliver);
			try {
				assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
				for (int index = 0; index < OperationalAlerts.CAPACITY + 1; index++) {
					seconds.addAndGet(Duration.ofMinutes(5).toSeconds());
					alerts.offer(LOGIN, Kind.WARNING);
				}
				assertThat(meters.get("gtog.operational.alerts.dropped").counter().count()).isEqualTo(1);
			} finally {
				release.countDown();
			}
			pending.get(5, TimeUnit.SECONDS);
		}
		for (int index = 0; index < 5; index++) { alerts.deliver(); }
		var messages = ArgumentCaptor.forClass(String.class);
		verify(transport, times(5)).send(messages.capture());
		assertThat(messages.getAllValues()).allSatisfy(text -> assertThat(text.lines().count()).isLessThanOrEqualTo(21));
	}

	@Test
	void sendsFromTheDedicatedWorker() throws Exception {
		var sender = new CompletableFuture<String>();
		when(transport.send(anyString())).thenAnswer(invocation -> {
			sender.complete(Thread.currentThread().getName());
			return true;
		});
		try (alerts) {
			alerts.start();
			alerts.offer(LOGIN, Kind.CRITICAL);
			assertThat(sender.get(10, TimeUnit.SECONDS)).isEqualTo("operational-alerts");
		}
	}

	@Test
	void dropsFailedDeliveriesWithoutRetryAndLogsOnlyFixedDiagnostics(CapturedOutput output) throws Exception {
		when(transport.send(anyString())).thenThrow(new IOException("https://example.test/secret"))
				.thenReturn(false, true);
		alerts.offer(LOGIN, Kind.WARNING);
		alerts.deliver();
		alerts.deliver();
		alerts.offer(LOGIN, Kind.CRITICAL);
		alerts.deliver();
		alerts.offer(LOGIN, Kind.PROTECTION_STARTED);
		alerts.deliver();
		verify(transport, times(3)).send(anyString());
		assertThat(output).containsOnlyOnce("OPERATIONAL_TELEGRAM_DELIVERY_FAILED")
				.containsOnlyOnce("OPERATIONAL_TELEGRAM_DELIVERY_RECOVERED").doesNotContain("example.test", "secret");
		assertThat(meters.get("gtog.operational.alerts.delivery").tag("outcome", "failed").counter().count())
				.isEqualTo(2);
	}

	private OperationalConfigurationRefresh refresh(OperationalConfigurationReader reader, boolean production) {
		var engine = new OperationalControlEngine(production, seconds::get, Map.of(), alerts::transition);
		return new OperationalConfigurationRefresh(reader, engine, new OperationalMetrics(meters, engine), alerts);
	}

	private static ReadResult snapshot(OperationalPolicy policy) {
		return new ReadResult(Map.of(OUTBOUND_EMAIL, policy), Set.of());
	}

	private String message() throws Exception {
		var message = ArgumentCaptor.forClass(String.class);
		verify(transport).send(message.capture());
		return message.getValue();
	}
}

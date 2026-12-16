package com.gtog.shared.operational.infrastructure;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine.Transition;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

final class OperationalAlerts implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger(OperationalAlerts.class);
	private static final long DUPLICATE_INTERVAL = Duration.ofMinutes(5).toNanos();
	static final int CAPACITY = 64;
	private static final int BATCH_SIZE = 20;

	enum Kind {
		WARNING("Umbral de advertencia alcanzado"),
		CRITICAL("Umbral crítico alcanzado"),
		PROTECTION_STARTED("Protección automática activada"),
		PROTECTION_ENDED("Protección automática finalizada"),
		SUSPENDED("Suspensión manual"),
		REACTIVATED("Reactivación manual"),
		CONFIGURATION_INVALID("Configuración ausente o inválida"),
		CONFIGURATION_RECOVERED("Configuración válida restaurada"),
		READ_FAILED("Lectura de controles operativos no disponible"),
		READ_RECOVERED("Lectura de controles operativos restaurada");

		private final String label;

		Kind(String label) { this.label = label; }
	}

	private record Alert(Operation operation, Kind kind) {
		String line() {
			return operation == null ? kind.label : operation.name() + " · " + kind.label;
		}
	}

	@FunctionalInterface
	interface Transport extends AutoCloseable {
		boolean send(String message) throws IOException, InterruptedException;

		@Override
		default void close() {}
	}

	private final Transport transport;
	private final LongSupplier nanos;
	private final ArrayBlockingQueue<Alert> queue = new ArrayBlockingQueue<>(CAPACITY);
	private final Map<Alert, Long> lastQueued = new HashMap<>();
	private final Counter dropped;
	private final Counter accepted;
	private final Counter failed;
	private ScheduledExecutorService worker;
	private boolean deliveryFailed;

	OperationalAlerts(Transport transport, MeterRegistry meters, LongSupplier nanos) {
		this.transport = transport;
		this.nanos = nanos;
		dropped = meters.counter("gtog.operational.alerts.dropped");
		accepted = meters.counter("gtog.operational.alerts.delivery", "outcome", "accepted");
		failed = meters.counter("gtog.operational.alerts.delivery", "outcome", "failed");
	}

	void start() {
		if (transport == null) { return; }
		worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform()
				.daemon().name("operational-alerts").factory());
		worker.scheduleWithFixedDelay(this::deliver, 5, 5, TimeUnit.SECONDS);
	}

	void transition(Operation operation, Transition transition) {
		switch (transition) {
			case WARNING -> offer(operation, Kind.WARNING);
			case CRITICAL -> offer(operation, Kind.CRITICAL);
			case PROTECTION_STARTED -> offer(operation, Kind.PROTECTION_STARTED);
			case PROTECTION_ENDED -> offer(operation, Kind.PROTECTION_ENDED);
			default -> {}
		}
	}

	synchronized void offer(Operation operation, Kind kind) {
		if (transport == null) { return; }
		var alert = new Alert(operation, kind);
		long now = nanos.getAsLong();
		var previous = lastQueued.get(alert);
		if (previous != null && now - previous < DUPLICATE_INTERVAL) { return; }
		if (queue.offer(alert)) {
			lastQueued.put(alert, now);
		} else {
			dropped.increment();
		}
	}

	void deliver() {
		var batch = new ArrayList<Alert>(BATCH_SIZE);
		queue.drainTo(batch, BATCH_SIZE);
		if (batch.isEmpty()) { return; }
		String message = batch.stream().map(Alert::line).collect(Collectors.joining("\n", "GTog · Alertas operativas\n", ""));
		boolean sent = false;
		try {
			sent = transport.send(message);
		} catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException failure) {
			// El diagnóstico del cliente puede contener la URL autenticada.
		}
		if (sent) {
			accepted.increment();
			if (deliveryFailed) { LOG.info("OPERATIONAL_TELEGRAM_DELIVERY_RECOVERED"); }
		} else {
			failed.increment();
			if (!deliveryFailed) { LOG.warn("OPERATIONAL_TELEGRAM_DELIVERY_FAILED"); }
		}
		deliveryFailed = !sent;
	}

	@Override
	public void close() {
		if (worker != null) { worker.shutdownNow(); }
		if (transport != null) { transport.close(); }
	}
}

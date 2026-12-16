package com.gtog.shared.operational.infrastructure;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalConfigurationReader;
import com.gtog.shared.operational.OperationalConfigurationReader.ReadResult;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.infrastructure.OperationalAlerts.Kind;

@Component
class OperationalConfigurationRefresh {
	private static final Logger LOG = LoggerFactory.getLogger(OperationalConfigurationRefresh.class);
	private final OperationalConfigurationReader reader;
	private final OperationalControlEngine engine;
	private final OperationalMetrics metrics;
	private final OperationalAlerts alerts;
	private final AtomicBoolean refreshing = new AtomicBoolean();
	private final EnumMap<Operation, Boolean> lastEnabled = new EnumMap<>(Operation.class);
	private final EnumSet<Operation> pendingAnomalies = EnumSet.noneOf(Operation.class);
	private final EnumSet<Operation> reportedAnomalies = EnumSet.noneOf(Operation.class);
	private Set<Operation> lastInvalid = Set.of();
	private boolean unavailable;
	private boolean readFailureReported;

	OperationalConfigurationRefresh(OperationalConfigurationReader reader, OperationalControlEngine engine,
			OperationalMetrics metrics, OperationalAlerts alerts) {
		this.reader = reader;
		this.engine = engine;
		this.metrics = metrics;
		this.alerts = alerts;
	}

	void refresh() {
		if (!refreshing.compareAndSet(false, true)) { return; }
		try {
			var result = read();
			if (result == null) { return; }
			engine.update(result.valid());
			metrics.refreshed(result.valid().keySet());
			if (!result.invalid().isEmpty()) { metrics.refreshFailure(true); }
			if (unavailable) { LOG.info("OPERATIONAL_CONFIGURATION_READ_RECOVERED"); }
			if (readFailureReported) { alerts.offer(null, Kind.READ_RECOVERED); }
			unavailable = false;
			readFailureReported = false;
			if (!result.invalid().equals(lastInvalid) && !result.invalid().isEmpty()) {
				LOG.warn("OPERATIONAL_CONFIGURATION_INVALID operations={}", result.invalid());
			}
			lastInvalid = result.invalid();
			observeDocuments(result);
		} finally {
			try {
				for (Operation operation : Operation.values()) { metrics.transitions(operation, engine.inspect(operation)); }
			} finally {
				refreshing.set(false);
			}
		}
	}

	private ReadResult read() {
		try {
			return reader.read();
		} catch (RuntimeException failure) {
			metrics.refreshFailure(false);
			if (!unavailable) {
				LOG.warn("OPERATIONAL_CONFIGURATION_READ_FAILED type={}", failure.getClass().getSimpleName());
			} else if (!readFailureReported) {
				alerts.offer(null, Kind.READ_FAILED);
				readFailureReported = true;
			}
			unavailable = true;
			return null;
		}
	}

	private void observeDocuments(ReadResult result) {
		for (var operation : Operation.values()) {
			var policy = result.valid().get(operation);
			if (policy != null) {
				pendingAnomalies.remove(operation);
				if (reportedAnomalies.remove(operation)) { alerts.offer(operation, Kind.CONFIGURATION_RECOVERED); }
				Boolean previous = lastEnabled.put(operation, policy.enabled());
				if (previous != null && previous != policy.enabled() && policy.notificationsEnabled()) {
					alerts.offer(operation, policy.enabled() ? Kind.REACTIVATED : Kind.SUSPENDED);
				}
			} else if (result.invalid().contains(operation) || engine.requiresExplicitConfiguration()
					|| lastEnabled.containsKey(operation) || pendingAnomalies.contains(operation)) {
				if (!pendingAnomalies.add(operation) && reportedAnomalies.add(operation)) {
					alerts.offer(operation, Kind.CONFIGURATION_INVALID);
				}
			}
		}
	}
}

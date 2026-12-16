package com.gtog.shared.operational.infrastructure;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalControlEngine.Status;
import com.gtog.shared.operational.OperationalControlEngine.Transition;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

@Component
class OperationalMetrics {
	private final MeterRegistry meters;
	private final Map<Operation, AtomicLong> refreshed = new EnumMap<>(Operation.class);

	OperationalMetrics(MeterRegistry meters, OperationalControlEngine engine) {
		this.meters = meters;
		for (var operation : Operation.values()) {
			var at = new AtomicLong();
			refreshed.put(operation, at);
			Gauge.builder("gtog.operational.configuration.age", at,
					value -> value.get() == 0 ? Double.NaN : TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - value.get()))
					.baseUnit("seconds").tag("operation", operation.name()).register(meters);
			Gauge.builder("gtog.operational.enabled", engine, value -> value.enabled(operation) ? 1 : 0)
					.tag("operation", operation.name()).register(meters);
		}
	}

	enum Boundary { HTTP, JOB, RECIPIENT }
	enum Outcome { SUCCESS, BUSINESS_REJECTION, TECHNICAL_ERROR }
	enum Reason { DISABLED, UNCONFIGURED, CAPACITY, LOGIN_GUARD }

	void received(Operation op, Boundary boundary) { count("received", op, boundary).increment(); }
	void admitted(Operation op, Boundary boundary) { count("admitted", op, boundary).increment(); }

	void completed(Operation op, Boundary boundary, Outcome outcome) {
		count("completed", op, boundary, "outcome", outcome.name()).increment();
	}

	void rejected(Operation op, Boundary boundary, Reason reason) {
		count("rejected", op, boundary, "reason", reason.name()).increment();
	}

	void transitions(Operation op, Status status) {
		for (Transition transition : status.transitions()) {
			meters.counter("gtog.operational.transitions", "operation", op.name(), "transition", transition.name()).increment();
		}
	}

	void refreshed(Set<Operation> operations) {
		long now = System.nanoTime();
		operations.forEach(operation -> refreshed.get(operation).set(now));
	}

	void refreshFailure(boolean invalidDocument) {
		meters.counter("gtog.operational.refresh.failures", "reason", invalidDocument ? "INVALID_DOCUMENT" : "READ_FAILURE").increment();
	}

	private io.micrometer.core.instrument.Counter count(String name, Operation op, Boundary boundary, String... extra) {
		return meters.counter("gtog.operational." + name, io.micrometer.core.instrument.Tags.of(
				"operation", op.name(), "boundary", boundary.name()).and(extra));
	}
}

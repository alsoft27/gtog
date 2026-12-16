package com.gtog.shared.operational.infrastructure;

import org.springframework.stereotype.Component;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalMailControl;

import static com.gtog.shared.operational.infrastructure.OperationalMetrics.Boundary.*;
import static com.gtog.shared.operational.infrastructure.OperationalMetrics.Outcome.*;

@Component
class OperationalMailAdapter implements OperationalMailControl {
	private final OperationalControlEngine engine;
	private final OperationalMetrics metrics;

	OperationalMailAdapter(OperationalControlEngine engine, OperationalMetrics metrics) {
		this.engine = engine;
		this.metrics = metrics;
	}

	@Override
	public boolean runJob(Operation operation, Runnable work) {
		metrics.received(operation, JOB);
		var decision = engine.admit(operation);
		metrics.transitions(operation, decision.status());
		if (!decision.admitted()) {
			metrics.rejected(operation, JOB, reason(decision.status()));
			return false;
		}
		metrics.admitted(operation, JOB);
		var outcome = TECHNICAL_ERROR;
		try {
			work.run();
			outcome = SUCCESS;
			return true;
		} finally {
			metrics.completed(operation, JOB, outcome);
		}
	}

	@Override
	public boolean beforeReservation(Operation operation) { return checkRecipient(operation, false); }

	@Override
	public boolean allowRecipient(Operation operation) { return checkRecipient(operation, true); }

	private boolean checkRecipient(Operation operation, boolean delivery) {
		var status = engine.inspect(operation);
		metrics.transitions(operation, status);
		if (status.state() == OperationalControlEngine.State.DISABLED
				|| status.state() == OperationalControlEngine.State.UNCONFIGURED) {
			metrics.received(operation, RECIPIENT);
			metrics.rejected(operation, RECIPIENT, reason(status));
			return false;
		}
		if (delivery) {
			metrics.received(operation, RECIPIENT);
			metrics.admitted(operation, RECIPIENT);
		}
		return true;
	}

	static OperationalMetrics.Reason reason(OperationalControlEngine.Status status) {
		return switch (status.state()) {
			case UNCONFIGURED -> OperationalMetrics.Reason.UNCONFIGURED;
			case DISABLED -> OperationalMetrics.Reason.DISABLED;
			default -> OperationalMetrics.Reason.CAPACITY;
		};
	}
}

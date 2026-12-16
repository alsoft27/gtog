package com.gtog.shared.operational.infrastructure;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalConfigurationReader;
import com.gtog.shared.operational.OperationalControlEngine;

@Component
class OperationalConfigurationRefresh {
	private static final Logger LOG = LoggerFactory.getLogger(OperationalConfigurationRefresh.class);
	private final OperationalConfigurationReader reader;
	private final OperationalControlEngine engine;
	private final AtomicBoolean refreshing = new AtomicBoolean();
	private Set<Operation> lastInvalid = Set.of();
	private boolean unavailable;

	OperationalConfigurationRefresh(OperationalConfigurationReader reader, OperationalControlEngine engine) {
		this.reader = reader;
		this.engine = engine;
	}

	void refresh() {
		if (!refreshing.compareAndSet(false, true)) { return; }
		try {
			var result = reader.read();
			engine.update(result.valid());
			if (unavailable) { LOG.info("OPERATIONAL_CONFIGURATION_READ_RECOVERED"); }
			unavailable = false;
			if (!result.invalid().equals(lastInvalid) && !result.invalid().isEmpty()) {
				LOG.warn("OPERATIONAL_CONFIGURATION_INVALID operations={}", result.invalid());
			}
			lastInvalid = result.invalid();
		} catch (RuntimeException failure) {
			if (!unavailable) {
				LOG.warn("OPERATIONAL_CONFIGURATION_READ_FAILED type={}", failure.getClass().getSimpleName());
			}
			unavailable = true;
		} finally {
			refreshing.set(false);
		}
	}
}

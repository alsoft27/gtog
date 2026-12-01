package com.gtog.event.application;

import java.util.function.Supplier;
import com.gtog.event.domain.port.out.EventConsistencyPort;

enum DirectEventConsistency implements EventConsistencyPort {
	INSTANCE;

	@Override public <T> T write(Supplier<T> operation) { return operation.get(); }
	@Override public <T> T snapshot(Supplier<T> operation) { return operation.get(); }
}

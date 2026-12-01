package com.gtog.event.domain.port.out;

import java.util.function.Supplier;

public interface EventConsistencyPort {
	<T> T write(Supplier<T> operation);
	<T> T snapshot(Supplier<T> operation);
}

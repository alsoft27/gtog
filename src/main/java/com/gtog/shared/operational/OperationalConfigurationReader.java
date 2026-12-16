package com.gtog.shared.operational;

import java.util.Map;
import java.util.Set;

public interface OperationalConfigurationReader {
	ReadResult read();

	record ReadResult(Map<Operation, OperationalPolicy> valid, Set<Operation> invalid) {
		public ReadResult {
			valid = Map.copyOf(valid);
			invalid = Set.copyOf(invalid);
		}
	}
}

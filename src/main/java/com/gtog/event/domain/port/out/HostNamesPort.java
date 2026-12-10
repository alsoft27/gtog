package com.gtog.event.domain.port.out;

import java.util.Map;
import java.util.Set;

public interface HostNamesPort {
	Map<String, String> findNames(Set<String> hostIds);
}

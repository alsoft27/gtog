package com.gtog.shared.operational.infrastructure;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalPolicy;

record OperationalPolicySettings(Boolean enabled, Boolean monitoringEnabled, Boolean notificationsEnabled,
		Integer windowSeconds, Integer warningThreshold, Integer criticalThreshold, Integer maxAccepted,
		ProtectionSettings protection) {

	OperationalPolicy toPolicy(Operation operation) {
		if (enabled == null) { throw new IllegalArgumentException("Missing operational enabled flag"); }
		if (operation.switchOnly()) {
			if (windowSeconds != null || warningThreshold != null || criticalThreshold != null || maxAccepted != null
					|| protection != null) {
				throw new IllegalArgumentException("Unexpected operational thresholds");
			}
			return new OperationalPolicy(enabled, Boolean.TRUE.equals(monitoringEnabled),
					Boolean.TRUE.equals(notificationsEnabled), null, null);
		}
		if (windowSeconds == null || warningThreshold == null || criticalThreshold == null
				|| monitoringEnabled == null || notificationsEnabled == null) {
			throw new IllegalArgumentException("Missing operational policy fields");
		}
		var window = new OperationalPolicy.Window(windowSeconds, warningThreshold, criticalThreshold, maxAccepted);
		return new OperationalPolicy(enabled, monitoringEnabled, notificationsEnabled, window,
				protection == null ? null : protection.toProtection());
	}

	record ProtectionSettings(Boolean enabled, Integer maxAccepted, Integer cooldownSeconds) {
		OperationalPolicy.Protection toProtection() {
			if (Boolean.FALSE.equals(enabled) && maxAccepted == null && cooldownSeconds == null) { return null; }
			if (!Boolean.TRUE.equals(enabled) || maxAccepted == null || cooldownSeconds == null) {
				throw new IllegalArgumentException("Invalid operational protection fields");
			}
			return new OperationalPolicy.Protection(maxAccepted, cooldownSeconds);
		}
	}
}

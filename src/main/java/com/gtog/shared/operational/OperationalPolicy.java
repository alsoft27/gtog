package com.gtog.shared.operational;

public record OperationalPolicy(boolean enabled, boolean monitoringEnabled, boolean notificationsEnabled,
		Window window, Protection protection) {
	public static final int MAX_WINDOW_SECONDS = 900;
	public static final int MAX_COOLDOWN_SECONDS = 3600;
	public static final int MAX_UNITS = 1_000_000;

	public OperationalPolicy {
		if (protection != null && (window == null || window.maxAccepted() == null
				|| protection.maxAccepted() >= window.maxAccepted()
				|| protection.maxAccepted() >= window.criticalThreshold())) {
			throw new IllegalArgumentException("Invalid reduced operational capacity");
		}
	}

	public static OperationalPolicy switchOnly(boolean enabled) {
		return new OperationalPolicy(enabled, false, false, null, null);
	}

	public record Window(int seconds, int warningThreshold, int criticalThreshold, Integer maxAccepted) {
		public Window {
			if (seconds < 1 || seconds > MAX_WINDOW_SECONDS || warningThreshold < 1
					|| criticalThreshold <= warningThreshold || criticalThreshold > MAX_UNITS
					|| (maxAccepted != null && (maxAccepted < criticalThreshold || maxAccepted > MAX_UNITS))) {
				throw new IllegalArgumentException("Invalid operational window or thresholds");
			}
		}
	}

	public record Protection(int maxAccepted, int cooldownSeconds) {
		public Protection {
			if (maxAccepted < 1 || maxAccepted > MAX_UNITS || cooldownSeconds < 1
					|| cooldownSeconds > MAX_COOLDOWN_SECONDS) {
				throw new IllegalArgumentException("Invalid operational protection");
			}
		}
	}
}

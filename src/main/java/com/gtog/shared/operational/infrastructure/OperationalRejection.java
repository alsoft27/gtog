package com.gtog.shared.operational.infrastructure;

public final class OperationalRejection extends RuntimeException {
	private final boolean unavailable;
	private final Long retryAfter;

	private OperationalRejection(boolean unavailable, Long retryAfter) {
		super(null, null, false, false);
		this.unavailable = unavailable;
		this.retryAfter = retryAfter;
	}

	static OperationalRejection unavailable() { return new OperationalRejection(true, null); }
	static OperationalRejection limited(Long retryAfter) { return new OperationalRejection(false, retryAfter); }
	public boolean isUnavailable() { return unavailable; }
	public Long retryAfter() { return retryAfter; }
}

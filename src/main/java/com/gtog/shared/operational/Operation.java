package com.gtog.shared.operational;

import com.gtog.shared.operational.OperationalPolicy.Protection;
import com.gtog.shared.operational.OperationalPolicy.Window;

public enum Operation {
	USER_REGISTRATION(300, 10, 30, 50, new Protection(15, 600)),
	LOGIN(60, 60, 100, 120),
	ACCOUNT_ACTIVATION(300, 20, 60, 100),
	ACCOUNT_ACTIVATION_PREVIEW(300, 40, 100, 200),
	ACTIVATION_RESEND(300, 10, 30, 50),
	PASSWORD_RECOVERY(300, 10, 30, 50),
	PASSWORD_RESET(300, 10, 30, 50),
	EVENT_CREATION(300, 20, 50, null),
	EVENT_PUBLICATION(300, 10, 25, null),
	GUEST_ADDITION(300, 150, 400, null),
	GUEST_BATCH_ADDITION(300, 150, 400, null),
	PUBLIC_JOIN(60, 40, 100, 150, new Protection(75, 120)),
	PARTICIPATION_RESPONSE(60, 100, 250, null),
	COMMENT_PUBLICATION(60, 30, 75, 120),
	AUTOMATIC_INVITATIONS(60, 10, 25, null),
	MANUAL_INVITATIONS(60, 10, 25, 40),
	VERIFICATION_EMAIL(60, 20, 60, 100),
	PASSWORD_RECOVERY_EMAIL(60, 20, 60, 100),
	POLL_NOTICES(),
	OUTBOUND_EMAIL();

	private final OperationalPolicy defaultPolicy;

	Operation() {
		this(OperationalPolicy.switchOnly(true));
	}

	Operation(int seconds, int warning, int critical, Integer maximum) {
		this(seconds, warning, critical, maximum, null);
	}

	Operation(int seconds, int warning, int critical, Integer maximum, Protection protection) {
		this(new OperationalPolicy(true, true, true, new Window(seconds, warning, critical, maximum), protection));
	}

	Operation(OperationalPolicy defaultPolicy) {
		this.defaultPolicy = defaultPolicy;
	}

	public OperationalPolicy defaultPolicy() { return defaultPolicy; }
	public boolean switchOnly() { return defaultPolicy.window() == null; }

	boolean sendsEmail() {
		return switch (this) {
			case AUTOMATIC_INVITATIONS, MANUAL_INVITATIONS, VERIFICATION_EMAIL, PASSWORD_RECOVERY_EMAIL,
					POLL_NOTICES -> true;
			default -> false;
		};
	}
}

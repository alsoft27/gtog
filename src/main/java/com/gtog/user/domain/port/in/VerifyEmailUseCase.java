package com.gtog.user.domain.port.in;

public interface VerifyEmailUseCase {
	Preview preview(String token);
	void verify(String token, String name, String newPassword, String timeZone);

	record Preview(String name, String email) {
		@Override public String toString() { return "VerificationPreview[redacted]"; }
	}
}

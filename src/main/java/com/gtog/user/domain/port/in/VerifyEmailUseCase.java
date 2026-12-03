package com.gtog.user.domain.port.in;

public interface VerifyEmailUseCase {
	void verify(String token, String newPassword, String timeZone);
}

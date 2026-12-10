package com.gtog.user.application;

import java.time.Clock;

import com.gtog.user.domain.model.AuthToken;
import com.gtog.user.domain.model.InvalidAuthTokenException;
import com.gtog.user.domain.model.Password;
import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.in.VerifyEmailUseCase;
import com.gtog.user.domain.port.out.PasswordHasherPort;
import com.gtog.user.domain.port.out.SessionInvalidationPort;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import org.springframework.stereotype.Service;

@Service
public class VerifyEmailService implements VerifyEmailUseCase {
	private final UserRepositoryPort users;
	private final PasswordHasherPort hasher;
	private final SessionInvalidationPort sessions;
	private final Clock clock;

	public VerifyEmailService(UserRepositoryPort users, PasswordHasherPort hasher, SessionInvalidationPort sessions, Clock clock) {
		this.users = users;
		this.hasher = hasher;
		this.sessions = sessions;
		this.clock = clock;
	}

	@Override
	public Preview preview(String raw) {
		String userId = pendingUserId(verificationHash(raw));
		return users.findById(userId).filter(user -> !user.isEmailVerified())
				.map(user -> new Preview(user.getName(), user.getEmail())).orElseThrow(InvalidAuthTokenException::new);
	}

	@Override
	public void verify(String raw, String name, String newPassword, String timeZone) {
		String hash = verificationHash(raw);
		User.validateName(name);
		Password.validateRaw(newPassword);
		User.validateTimeZone(timeZone);
		String userId = pendingUserId(hash);
		String passwordHash = hasher.hash(newPassword);
		sessions.changeCredentials(userId, () -> {
			if (!users.activate(userId, hash, clock.instant(), passwordHash, timeZone, name)) {
				throw new InvalidAuthTokenException();
			}
		});
	}

	private String pendingUserId(String hash) {
		return users.findPendingVerification(hash, clock.instant()).orElseThrow(InvalidAuthTokenException::new);
	}

	private String verificationHash(String raw) {
		if (!AuthToken.isWellFormed(raw)) { throw new InvalidAuthTokenException(); }
		return AuthToken.hash(raw);
	}
}

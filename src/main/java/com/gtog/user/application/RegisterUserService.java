package com.gtog.user.application;

import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.in.RegisterUserCommand;
import com.gtog.user.domain.port.in.RegisterUserUseCase;
import com.gtog.user.domain.port.in.ResendVerificationUseCase;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import org.springframework.stereotype.Service;

@Service
public class RegisterUserService implements RegisterUserUseCase {
	private final UserRepositoryPort users;
	private final ResendVerificationUseCase verification;

	public RegisterUserService(UserRepositoryPort users, ResendVerificationUseCase verification) {
		this.users = users;
		this.verification = verification;
	}

	@Override
	public void register(RegisterUserCommand command) {
		var pending = User.pendingRegistration(command.name(), command.email());
		users.insertPendingIfAbsent(pending);
		verification.resend(pending.getEmail());
	}
}

package com.gtog.user.infrastructure.out.security;

import java.util.Objects;
import java.util.stream.IntStream;

import com.gtog.user.domain.port.out.SessionInvalidationPort;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Component;

@Component
public class SessionInvalidationAdapter implements SessionInvalidationPort {
	private static final int LOCK_COUNT = 64;
	private final Object[] locks = IntStream.range(0, LOCK_COUNT).mapToObj(index -> new Object()).toArray();
	private final SessionRegistry registry;
	private final UserRepositoryPort users;

	public SessionInvalidationAdapter(SessionRegistry registry, UserRepositoryPort users) {
		this.registry = registry;
		this.users = users;
	}

	@Override
	public void invalidateAll(String userId) {
		synchronized (lock(userId)) {
			// El filtro invalida HttpSession y responde 401 en el siguiente acceso.
			for (Object principal : registry.getAllPrincipals()) {
				if (principal instanceof AuthenticatedUser user && user.getUserId().equals(userId)) {
					registry.getAllSessions(principal, false).forEach(SessionInformation::expireNow);
				}
			}
		}
	}

	@Override
	public void changeCredentials(String userId, Runnable change) {
		synchronized (lock(userId)) {
			change.run();
			invalidateAll(userId);
		}
	}

	public void registerWithCurrentCredentials(AuthenticatedUser principal, Runnable register) {
		synchronized (lock(principal.getUserId())) {
			boolean current = users.findById(principal.getUserId())
					.filter(user -> user.isEmailVerified() && user.getPassword() != null)
					.filter(user -> Objects.equals(user.getPassword().hash(), principal.getPassword())).isPresent();
			if (!current) { throw new BadCredentialsException("Invalid email or password"); }
			register.run();
		}
	}

	public <T> T withAccountLock(String userId, java.util.function.Supplier<T> operation) {
		synchronized (lock(userId)) {
			return operation.get();
		}
	}

	private Object lock(String userId) {
		return locks[Math.floorMod(userId.hashCode(), locks.length)];
	}
}

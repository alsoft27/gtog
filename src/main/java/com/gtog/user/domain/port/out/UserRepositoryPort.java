package com.gtog.user.domain.port.out;

import java.time.Instant;
import java.util.Optional;

import com.gtog.user.domain.model.User;

public interface UserRepositoryPort {

	Optional<User> findByEmail(String email);
	Optional<User> findById(String userId);
	void insertPendingIfAbsent(User user);
	boolean storeVerificationToken(String userId, String tokenHash, Instant expiresAt);
	Optional<String> findPendingVerification(String tokenHash, Instant now);
	boolean activate(String userId, String tokenHash, Instant now, String passwordHash, String timeZone, String name);
	boolean updatePassword(String userId, String passwordHash, Instant tokenIssuedAt);
}

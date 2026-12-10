package com.gtog.user.infrastructure.out.persistence;

import java.util.Optional;
import java.util.function.Supplier;

import com.gtog.event.domain.model.GuestAccountLink;
import com.gtog.event.domain.model.ParticipantAccount;
import com.gtog.event.domain.model.ParticipantAccountRaceException;
import com.gtog.event.domain.port.out.ParticipantAccountWritePort;
import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.in.ResendVerificationUseCase;
import com.gtog.user.domain.port.out.UserRepositoryPort;
import com.gtog.user.infrastructure.out.security.SessionInvalidationAdapter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

@Component
class ParticipantAccountLookupAdapter implements ParticipantAccountWritePort {
	private final UserRepositoryPort users;
	private final MongoTemplate mongo;
	private final UserMapper mapper;
	private final SessionInvalidationAdapter sessions;
	private final ResendVerificationUseCase verification;

	ParticipantAccountLookupAdapter(UserRepositoryPort users, MongoTemplate mongo, UserMapper mapper,
			SessionInvalidationAdapter sessions, ResendVerificationUseCase verification) {
		this.users = users;
		this.mongo = mongo;
		this.mapper = mapper;
		this.sessions = sessions;
		this.verification = verification;
	}

	@Override
	public Optional<ParticipantAccount> findByEmail(String normalizedEmail) {
		return users.findByEmail(normalizedEmail).map(this::account);
	}

	@Override
	public ParticipantAccount createPending(String name, String identityEmail) {
		var pending = User.pendingRegistration(name, identityEmail);
		try {
			mongo.insert(mapper.toDocument(pending));
			return account(pending);
		} catch (DuplicateKeyException conflict) {
			throw new ParticipantAccountRaceException();
		}
	}

	@Override
	public boolean fenceAccount(ParticipantAccount account) {
		var link = account.link();
		var criteria = Criteria.where("id").is(link.userId()).and("email").is(link.identityEmail());
		if (account.active()) { criteria.and("emailVerified").is(true); }
		else { criteria.and("emailVerified").ne(true); }
		// Una escritura real impide que una lectura antigua de cuenta pendiente autorice después de activar.
		return mongo.updateFirst(Query.query(criteria), new Update().inc("participationWriteFence", 1),
				UserDocument.class).getModifiedCount() == 1;
	}

	@Override public <T> T withAccountLock(String userId, Supplier<T> operation) {
		return sessions.withAccountLock(userId, operation);
	}

	@Override public void requestVerification(String identityEmail) {
		verification.resend(identityEmail);
	}

	private ParticipantAccount account(User user) {
		return new ParticipantAccount(new GuestAccountLink(user.getId(), user.getEmail()), user.getName(), user.isEmailVerified());
	}
}

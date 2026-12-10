package com.gtog.user.infrastructure.out.persistence;

import java.time.Instant;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gtog.user.domain.model.AuthTokenPurpose;
import com.gtog.user.domain.model.User;
import com.gtog.user.domain.port.out.UserRepositoryPort;

@Component
public class UserRepositoryAdapter implements UserRepositoryPort {

	private final UserMongoRepository userMongoRepository;
	private final UserMapper userMapper;
	private final MongoTemplate mongo;

	public UserRepositoryAdapter(UserMongoRepository userMongoRepository, UserMapper userMapper, MongoTemplate mongo) {
		this.userMongoRepository = userMongoRepository;
		this.userMapper = userMapper;
		this.mongo = mongo;
	}

	@Override
	public Optional<User> findByEmail(String email) {
		return userMongoRepository.findByEmail(email).map(userMapper::toDomain);
	}
	@Override public Optional<User> findById(String userId) { return userMongoRepository.findById(userId).map(userMapper::toDomain); }
	@Override
	public void insertPendingIfAbsent(User user) {
		var email = Query.query(Criteria.where("email").is(user.getEmail()));
		var insert = new Update().setOnInsert("id", user.getId()).setOnInsert("name", user.getName())
				.setOnInsert("emailVerified", false);
		try {
			mongo.upsert(email, insert, UserDocument.class);
		} catch (DuplicateKeyException conflict) {
			// Una alta concurrente con el mismo correo conserva la primera cuenta.
			if (!mongo.exists(email, UserDocument.class)) { throw conflict; }
		}
	}

	@Override
	public boolean storeVerificationToken(String userId, String tokenHash, Instant expiresAt) {
		return updateUser(pending().and("id").is(userId),
				new Update().set("verificationHash", tokenHash).set("verificationExpiresAt", expiresAt));
	}

	@Override
	public Optional<String> findPendingVerification(String tokenHash, Instant now) {
		var query = Query.query(currentVerification(tokenHash, now));
		query.fields().include("id");
		return Optional.ofNullable(mongo.findOne(query, UserDocument.class)).map(UserDocument::getId)
				.or(() -> legacyVerification(tokenHash, now)
						.filter(userId -> mongo.exists(Query.query(legacyPendingUser(userId)), UserDocument.class)));
	}

	@Override
	public boolean activate(String userId, String tokenHash, Instant now, String passwordHash, String timeZone, String name) {
		var activation = new Update().set("passwordHash", passwordHash).set("timeZone", timeZone).set("name", name)
				.set("emailVerified", true).set("activatedAt", now)
				.unset("verificationHash").unset("verificationExpiresAt");
		return updateUser(currentVerification(tokenHash, now).and("id").is(userId), activation)
				|| legacyVerification(tokenHash, now).filter(userId::equals)
						.map(id -> updateUser(legacyPendingUser(id), activation)).orElse(false);
	}

	@Override
	public boolean updatePassword(String userId, String passwordHash, Instant tokenIssuedAt) {
		var currentAccount = Criteria.where("id").is(userId).and("emailVerified").is(true);
		var legacyAccount = Criteria.where("activatedAt").exists(false);
		var validIssuance = tokenIssuedAt == null ? legacyAccount
				: new Criteria().orOperator(legacyAccount, Criteria.where("activatedAt").lte(tokenIssuedAt));
		return updateUser(currentAccount.andOperator(validIssuance), new Update().set("passwordHash", passwordHash));
	}

	private Criteria currentVerification(String tokenHash, Instant now) {
		return pending().and("verificationHash").is(tokenHash).and("verificationExpiresAt").gt(now);
	}

	private Optional<String> legacyVerification(String tokenHash, Instant now) {
		var query = Query.query(Criteria.where("hash").is(tokenHash)
				.and("purpose").is(AuthTokenPurpose.EMAIL_VERIFICATION.name()).and("expiresAt").gt(now));
		return Optional.ofNullable(mongo.findOne(query, AuthTokenDocument.class)).map(AuthTokenDocument::userId);
	}

	private Criteria legacyPendingUser(String userId) {
		// El primer reenvío en el nuevo formato invalida el enlace legado.
		return pending().and("id").is(userId).and("verificationHash").exists(false);
	}

	private Criteria pending() {
		return Criteria.where("emailVerified").ne(true);
	}

	private boolean updateUser(Criteria filter, Update update) {
		return mongo.updateFirst(Query.query(filter), update, UserDocument.class).getMatchedCount() == 1;
	}
}

package com.gtog.event.infrastructure.out.persistence;

import java.util.function.Supplier;

import com.gtog.event.domain.model.EventConcurrentModificationException;
import com.gtog.event.domain.model.ParticipantAccountRaceException;
import com.gtog.event.domain.port.out.EventConsistencyPort;
import com.mongodb.MongoException;
import com.mongodb.ReadConcern;
import com.mongodb.TransactionOptions;
import com.mongodb.WriteConcern;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class MongoEventConsistencyAdapter implements EventConsistencyPort {
	private static final int MAX_ATTEMPTS = 5;
	private final TransactionTemplate writes;
	private final TransactionTemplate reads;

	MongoEventConsistencyAdapter(MongoDatabaseFactory factory) {
		var options = TransactionOptions.builder()
				.readConcern(ReadConcern.SNAPSHOT).writeConcern(WriteConcern.MAJORITY).build();
		var manager = new MongoTransactionManager(factory, options) {
			@Override
			protected void doCommit(MongoTransactionObject transaction) {
				// Ante un resultado incierto se reintenta solo el commit de esta sesión.
				for (int attempt = 1; ; attempt++) {
					try {
						transaction.commitTransaction();
						return;
					} catch (MongoException failure) {
						if (attempt == MAX_ATTEMPTS || !failure.hasErrorLabel("UnknownTransactionCommitResult")) {
							throw failure;
						}
					}
				}
			}
		};
		writes = new TransactionTemplate(manager);
		reads = new TransactionTemplate(manager);
		reads.setReadOnly(true);
	}

	@Override
	public <T> T write(Supplier<T> operation) {
		for (int attempt = 1; ; attempt++) {
			try {
				return writes.execute(status -> operation.get());
			} catch (RuntimeException failure) {
				if (!(failure instanceof ParticipantAccountRaceException) && !isTransient(failure)) { throw failure; }
				if (attempt == MAX_ATTEMPTS) { throw new EventConcurrentModificationException(); }
				try {
					Thread.sleep(25L * attempt);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw new EventConcurrentModificationException();
				}
			}
		}
	}

	@Override
	public <T> T snapshot(Supplier<T> operation) {
		return reads.execute(status -> operation.get());
	}

	static boolean isTransient(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof MongoException mongo) {
				if (mongo.hasErrorLabel("UnknownTransactionCommitResult")) { return false; }
				if (mongo.hasErrorLabel("TransientTransactionError")) { return true; }
			}
		}
		return false;
	}
}

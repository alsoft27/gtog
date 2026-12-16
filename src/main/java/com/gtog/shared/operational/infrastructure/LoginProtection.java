package com.gtog.shared.operational.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class LoginProtection {
	private final LongSupplier seconds;
	private final int window;
	private final int pause;
	private final int threshold;
	private final int concurrent;
	private final int capacity;
	private final Mac hmac;
	private final Map<String, Attempts> accounts = new HashMap<>();
	private int inFlight;

	LoginProtection(LongSupplier seconds, int window, int pause, int threshold, int concurrent, int capacity) {
		if (window < 1 || window > 3600 || pause < 1 || pause > window || threshold < 1 || threshold > 100
				|| concurrent < 1 || concurrent > 64 || capacity < 1 || capacity > 65536) {
			throw new IllegalArgumentException("Invalid operational login settings");
		}
		this.seconds = seconds;
		this.window = window;
		this.pause = pause;
		this.threshold = threshold;
		this.concurrent = concurrent;
		this.capacity = capacity;
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		try {
			hmac = Mac.getInstance("HmacSHA256");
			hmac.init(new SecretKeySpec(key, "HmacSHA256"));
		} catch (GeneralSecurityException failure) {
			throw new IllegalStateException("Cannot initialise operational login protection", failure);
		}
	}

	synchronized Permit acquire(String identifier) {
		long now = seconds.getAsLong();
		var key = HexFormat.of().formatHex(hmac.doFinal(identifier.strip().toLowerCase(Locale.ROOT)
				.getBytes(StandardCharsets.UTF_8)));
		var attempts = accounts.get(key);
		if (attempts != null) {
			prune(attempts, now);
			if (attempts.pausedUntil > now) { throw OperationalRejection.limited(attempts.pausedUntil - now); }
			if (attempts.failures.size() + attempts.inFlight >= threshold) { throw OperationalRejection.limited(null); }
		}
		if (inFlight >= concurrent) { throw OperationalRejection.limited(null); }
		if (attempts == null) {
			if (accounts.size() >= capacity) {
				accounts.values().removeIf(candidate -> {
					prune(candidate, now);
					return candidate.inFlight == 0 && candidate.failures.isEmpty() && candidate.pausedUntil <= now;
				});
			}
			if (accounts.size() < capacity) {
				attempts = new Attempts();
				accounts.put(key, attempts);
			}
		}
		inFlight++;
		if (attempts != null) { attempts.inFlight++; }
		return new Permit(key, attempts);
	}

	private void prune(Attempts attempts, long now) {
		while (!attempts.failures.isEmpty() && attempts.failures.getFirst() <= now - window) {
			attempts.failures.removeFirst();
		}
	}

	enum Result { SUCCESS, INVALID_CREDENTIALS, TECHNICAL_ERROR }

	final class Permit {
		private final String key;
		private final Attempts attempts;

		private Permit(String key, Attempts attempts) {
			this.key = key;
			this.attempts = attempts;
		}

		void finish(Result result) {
			synchronized (LoginProtection.this) {
				inFlight--;
				if (attempts == null) { return; }
				attempts.inFlight--;
				long now = seconds.getAsLong();
				prune(attempts, now);
				if (result == Result.SUCCESS) { attempts.failures.clear(); }
				if (result == Result.INVALID_CREDENTIALS) {
					attempts.failures.addLast(now);
					if (attempts.failures.size() >= threshold) {
						attempts.failures.clear();
						attempts.pausedUntil = now + pause;
					}
				}
				if (attempts.inFlight == 0 && attempts.failures.isEmpty() && attempts.pausedUntil <= now) {
					accounts.remove(key);
				}
			}
		}
	}

	private static final class Attempts {
		private final ArrayDeque<Long> failures = new ArrayDeque<>();
		private long pausedUntil;
		private int inFlight;
	}
}

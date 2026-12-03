package com.gtog.user.domain.model;

import java.nio.charset.StandardCharsets;

import com.gtog.user.domain.port.out.PasswordHasherPort;

public final class Password {

	private static final int MIN_LENGTH = 8;
	private static final int MAX_UTF8_BYTES = 72;

	private final String hash;

	private Password(String hash) {
		this.hash = hash;
	}

	/** Para usuarios nuevos: valida la longitud del texto en claro y hashea. */
	public static Password of(String raw, PasswordHasherPort hasher) {
		validateRaw(raw);
		return new Password(hasher.hash(raw));
	}

	/** Valida sin calcular el hash: el restablecimiento debe hacerlo antes de consumir el token. */
	public static void validateRaw(String raw) {
		if (raw == null || raw.length() < MIN_LENGTH) {
			throw new PasswordTooShortException();
		}
		if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) {
			throw new PasswordTooLongException();
		}
	}

	/** Para rehidratación desde persistencia: envuelve un hash ya almacenado sin revalidar. */
	public static Password fromHash(String hash) {
		return new Password(hash);
	}

	public String hash() {
		return hash;
	}
}

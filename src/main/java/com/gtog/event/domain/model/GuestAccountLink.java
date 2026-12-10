package com.gtog.event.domain.model;

import java.util.Locale;
import java.util.regex.Pattern;

public record GuestAccountLink(String userId, String identityEmail) {
	private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

	public GuestAccountLink {
		if (userId == null || userId.isBlank()) { throw new IllegalArgumentException("Account id is required"); }
		identityEmail = normalizeEmail(identityEmail);
		if (identityEmail == null) { throw new InvalidGuestEmailException(); }
	}

	static String normalizeEmail(String value) {
		if (value == null || value.isBlank()) { return null; }
		String normalized = value.strip().toLowerCase(Locale.ROOT);
		if (!EMAIL_PATTERN.matcher(normalized).matches()) { throw new InvalidGuestEmailException(); }
		return normalized;
	}

	boolean conflictsWith(GuestAccountLink other) {
		return other != null && (userId.equals(other.userId) || identityEmail.equals(other.identityEmail));
	}

	@Override public String toString() { return "GuestAccountLink[redacted]"; }
}

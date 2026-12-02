package com.gtog.user.domain.model;

import com.gtog.shared.mail.MailContent;

public record AuthEmail(String recipient, String subject, MailContent content) {
	public String body() { return content.plainText(); }

	@Override public String toString() { return "AuthEmail[redacted]"; }
}

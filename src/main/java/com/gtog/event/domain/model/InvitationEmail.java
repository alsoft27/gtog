package com.gtog.event.domain.model;

import com.gtog.shared.mail.MailContent;

public record InvitationEmail(String recipient, String subject, MailContent content) {
	public String body() { return content.plainText(); }

	@Override
	public String toString() {
		return "InvitationEmail[redacted]";
	}
}

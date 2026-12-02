package com.gtog.shared.mail;

import java.util.ArrayList;
import java.util.List;

/** Contenido de correo autorizado por el caso de uso, con independencia del formato de envío. */
public record MailContent(String category, String title, String introduction, String details, String actionLabel,
		String actionUrl, String footer) {

	public String plainText() {
		List<String> paragraphs = new ArrayList<>();
		paragraphs.add(introduction);
		if (!details.isBlank()) { paragraphs.add(details); }
		paragraphs.add(actionLabel + ":\n" + actionUrl);
		paragraphs.add(footer);
		return String.join("\n\n", paragraphs);
	}

	@Override
	public String toString() { return "MailContent[redacted]"; }
}

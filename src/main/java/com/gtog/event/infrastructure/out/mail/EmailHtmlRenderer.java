package com.gtog.event.infrastructure.out.mail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.gtog.shared.mail.MailContent;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.util.HtmlUtils;

final class EmailHtmlRenderer {
	static final String LOGO_CONTENT_ID = "gtog-logo";
	static final String LOGO_RESOURCE = "mail/gtog-logo-oficial.png";

	private final String template;

	EmailHtmlRenderer() {
		try {
			template = new ClassPathResource("mail/message.html").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException exception) {
			throw new IllegalStateException("Cannot load the email layout", exception);
		}
	}

	String render(MailContent content) {
		return render(content, "cid:" + LOGO_CONTENT_ID);
	}

	String render(MailContent content, String logoSource) {
		return template.formatted(escape(content.title()), escape(logoSource), escape(content.category()),
				textWithBreaks(content.introduction()), textWithBreaks(content.details()), escape(content.actionUrl()),
				escape(content.actionLabel()), textWithBreaks(content.footer()));
	}

	private static String textWithBreaks(String text) {
		return escape(text).replace("\r\n", "\n").replace('\r', '\n').replace("\n", "<br>\n");
	}

	private static String escape(String text) {
		return HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name());
	}
}

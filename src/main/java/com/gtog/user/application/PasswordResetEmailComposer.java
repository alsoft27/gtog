package com.gtog.user.application;

import java.time.Duration;

import com.gtog.shared.mail.MailContent;
import com.gtog.user.domain.model.AuthEmail;

public final class PasswordResetEmailComposer {
	private final AuthEmailLink link;

	public PasswordResetEmailComposer(String base, String path) {
		this.link = new AuthEmailLink(base, path);
	}

	public AuthEmail compose(String recipient, String token, Duration ttl) {
		return new AuthEmail(recipient, "Restablece tu contraseña en GTog", new MailContent("Seguridad",
				"Restablece tu contraseña", "Usa este enlace para elegir una contraseña nueva para tu cuenta de GTog.",
				AuthEmailValidity.describe(ttl), "Restablecer mi contraseña", link.build(token),
				"Si no lo has pedido, ignóralo."));
	}
}

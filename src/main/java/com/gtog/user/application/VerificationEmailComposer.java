package com.gtog.user.application;

import java.time.Duration;

import com.gtog.shared.mail.MailContent;
import com.gtog.user.domain.model.AuthEmail;

public final class VerificationEmailComposer {
	private final AuthEmailLink link;

	public VerificationEmailComposer(String base, String path) {
		this.link = new AuthEmailLink(base, path);
	}

	public AuthEmail compose(String recipient, String token, Duration ttl) {
		return new AuthEmail(recipient, "Verifica tu correo en GTog", new MailContent("Cuenta",
				"Verifica tu correo electrónico", "Elige tu contraseña para verificar tu correo y activar tu cuenta de GTog.",
				AuthEmailValidity.describe(ttl), "Establecer mi contraseña", link.build(token),
				"Si no lo has pedido, ignóralo."));
	}
}

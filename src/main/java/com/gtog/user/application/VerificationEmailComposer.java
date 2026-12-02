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
				"Verifica tu correo electrónico", "Completa tu registro en GTog verificando tu dirección de correo.",
				AuthEmailValidity.describe(ttl), "Verificar mi correo", link.build(token),
				"Si no lo has pedido, ignóralo."));
	}
}

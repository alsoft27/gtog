package com.gtog.event.application;

import com.gtog.event.domain.model.InvitationEmail;
import com.gtog.event.domain.model.PollNoticeReason;
import com.gtog.shared.mail.MailContent;

public final class PollNoticeEmailComposer {
	private final InvitationLinkFactory links;

	public PollNoticeEmailComposer(String publicBaseUrl) {
		this.links = new InvitationLinkFactory(publicBaseUrl);
	}

	public InvitationEmail compose(String recipient, String eventId, String eventTitle, PollNoticeReason reason) {
		String title = switch (reason) {
			case DEADLINE_PASSED -> "Ha vencido el plazo de tu consulta";
			case ALL_GUESTS_ANSWERED -> "Todos los invitados han respondido";
		};
		String introduction = switch (reason) {
			case DEADLINE_PASSED -> "Ha vencido el plazo para responder a tu consulta. Ya puedes revisar la disponibilidad.";
			case ALL_GUESTS_ANSWERED -> "Todos los invitados de la ronda ya han respondido. La consulta sigue abierta hasta el plazo previsto.";
		};
		return new InvitationEmail(recipient, title + " · GTog", new MailContent("Consulta de fechas", title, introduction,
				"Consulta: " + InvitationMessageFormatter.singleLine(eventTitle), "Ver resultados", links.forTracking(eventId),
				"GTog · Este aviso se envía al anfitrión de la consulta."));
	}
}

package com.gtog.event.application;

import static com.gtog.event.application.InvitationMessageFormatter.singleLine;

import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.DatePollSchedule;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.InvitationEmail;
import com.gtog.event.domain.model.Modality;
import com.gtog.shared.mail.MailContent;

public final class InvitationEmailComposer {
	private final InvitationLinkFactory links;

	public InvitationEmailComposer(String publicBaseUrl) {
		this.links = new InvitationLinkFactory(publicBaseUrl);
	}

	public InvitationEmail compose(Event event, Guest guest, String hostName) {
		String host = singleLine(hostName);
		String title = singleLine(event.getTitle());
		String platform = event.getModality() == Modality.ONLINE ? event.getOnlineAccess().platform() : null;
		boolean poll = event.getSchedule() instanceof DatePollSchedule;
		String modality = event.getModality() == Modality.ONLINE ? "En línea" : "Presencial";
		String description = event.getDescription();
		// El formateador y el renderizador solo reciben datos públicos, sin secretos de la sala.
		String details = InvitationMessageFormatter.scheduleAndLocation(event.getSchedule(), event.getResponseDeadline(),
				event.getVenue() == null ? null : InvitationMessageFormatter.venue(event.getVenue()), platform).strip();
		if (!poll && event.getResponseDeadline() != null) {
			details += "\n" + InvitationMessageFormatter.responseDeadline(event.getResponseDeadline());
		}
		if (description != null && !description.isBlank()) {
			details = description.strip() + "\n\n" + details;
		}
		return new InvitationEmail(guest.getEmail(), title, new MailContent(poll ? "Fecha por definir · " + modality : modality,
				title, "Hola " + singleLine(guest.getName()) + ",\n\n" + host + " te invita a " + title + ".", details,
				poll ? "Indicar disponibilidad" : "Ver invitación", links.forGuest(guest.getToken()),
				"Este mensaje no admite respuestas: responde desde el enlace.\n\n"
						+ "Enviado por " + host + " a través de GTog. Si no esperabas esta invitación, ignórala."));
	}
}

package com.gtog.event.infrastructure.out.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.gtog.event.application.InvitationEmailComposer;
import com.gtog.event.application.PollNoticeEmailComposer;
import com.gtog.event.domain.model.CandidateDateDraft;
import com.gtog.event.domain.model.DatePollDraft;
import com.gtog.event.domain.model.Event;
import com.gtog.event.domain.model.EventType;
import com.gtog.event.domain.model.FixedDateFields;
import com.gtog.event.domain.model.Guest;
import com.gtog.event.domain.model.LinkVisibility;
import com.gtog.event.domain.model.Modality;
import com.gtog.event.domain.model.OnlineAccess;
import com.gtog.event.domain.model.PollNoticeReason;
import com.gtog.event.domain.model.Venue;
import com.gtog.shared.mail.MailContent;
import com.gtog.user.application.PasswordResetEmailComposer;
import com.gtog.user.application.VerificationEmailComposer;

class EmailPreviewsTest {
	private static final String BASE = "https://gtog.example";
	private static final String RECIPIENT = "lucia@example.com";
	private static final LocalDate DATE = LocalDate.of(2027, 5, 12);
	private final EmailHtmlRenderer renderer = new EmailHtmlRenderer();

	@Test
	void rendersAllTransactionalVariantsFromTheProductionComposers() throws Exception {
		var messages = samples();
		for (MailContent content : messages.values()) {
			String html = renderer.render(content);
			assertThat(html).contains("src=\"cid:gtog-logo\"", "alt=\"GTog\"", "#6554e8",
					"href=\"" + content.actionUrl() + "\"", content.actionLabel());
			assertThat(content.plainText()).contains(content.actionUrl(), content.actionLabel());
		}
		MailContent inPerson = messages.get("invitacion-presencial");
		assertThat(inPerson.plainText()).contains("Inicio: 12/05/2027", "Plazo para responder: 10/05/2027 20:00",
				"Nos reunimos & compartimos una comida.").doesNotContain("12/05/2027 00:00", "Fin:");
		assertThat(renderer.render(inPerson)).contains("Nos reunimos &amp; compartimos una comida.");
		MailContent online = messages.get("invitacion-online");
		assertThat(online.plainText()).contains("Plataforma: Google Meet", "Inicio: 12/05/2027 00:00", "Fin: 12/05/2027 01:00")
				.doesNotContain("Plazo para responder");
		assertThat(online.plainText() + renderer.render(online)).doesNotContain("meeting.example", "room-secret", "secret-password", "private-instructions");
		assertThat(renderer.render(messages.get("consulta-disponibilidad"))).contains("Fecha por definir", "sin hora definida", "12/05/2027 a las 20:00")
				.doesNotContain("Inicio:", "Fin:");
		if (Boolean.getBoolean("gtog.email.previews")) { writePreviews(messages); }
	}

	private static LinkedHashMap<String, MailContent> samples() {
		var messages = new LinkedHashMap<String, MailContent>();
		messages.put("verificacion", new VerificationEmailComposer(BASE, "/verify-email")
				.compose(RECIPIENT, "EJEMPLO_VERIFICACION", Duration.ofDays(1)).content());
		messages.put("recuperacion", new PasswordResetEmailComposer(BASE, "/reset-password")
				.compose(RECIPIENT, "EJEMPLO_RECUPERACION", Duration.ofHours(1)).content());
		var guest = Guest.create("Lucía", RECIPIENT, null, "EJEMPLO_INVITACION", phone -> phone);
		var venue = new Venue("Casa Olivo", "Calle del Olmo 8, Madrid", null, null, null, null);
		var invitations = new InvitationEmailComposer(BASE);
		messages.put("invitacion-presencial", invitations.compose(event("Comida entre amigos")
				.description("Nos reunimos & compartimos una comida.")
				.modality(Modality.IN_PERSON).venue(venue).fixedDates(new FixedDateFields(DATE, null, null, null))
				.responseDeadline(DATE.minusDays(2).atTime(20, 0)).build(), guest, "Nerea").content());
		messages.put("invitacion-online", invitations.compose(event("Club de lectura de invierno")
				.description("Comentaremos el último libro del trimestre.")
				.modality(Modality.ONLINE).onlineAccess(new OnlineAccess("Google Meet", "https://meeting.example",
						"room-secret", "secret-password", "private-instructions", LinkVisibility.ON_CONFIRMATION, null))
				.fixedDates(new FixedDateFields(DATE, LocalTime.MIDNIGHT, DATE, LocalTime.of(1, 0))).build(), guest, "Marcos").content());
		String pollTitle = "Cena de antiguos compañeros";
		messages.put("consulta-disponibilidad", invitations.compose(event(pollTitle).eventType(EventType.DATE_POLL)
				.description("Queremos encontrar un día para volver a vernos.").modality(Modality.IN_PERSON).venue(venue)
				.responseDeadline(DATE.minusDays(2).atTime(20, 0))
				.datePoll(new DatePollDraft(List.of(new CandidateDateDraft(DATE, LocalTime.of(20, 0)),
						new CandidateDateDraft(DATE.plusDays(1), null), new CandidateDateDraft(DATE.plusDays(4), LocalTime.of(21, 0)))))
				.build(), guest, "Irene").content());
		var notice = new PollNoticeEmailComposer(BASE);
		String pollId = "00000000-0000-4000-8000-000000000001";
		messages.put("aviso-plazo-vencido", notice.compose("irene@example.com", pollId, pollTitle, PollNoticeReason.DEADLINE_PASSED).content());
		messages.put("aviso-todos-han-respondido", notice.compose("irene@example.com", pollId, pollTitle, PollNoticeReason.ALL_GUESTS_ANSWERED).content());
		return messages;
	}

	private static Event.Builder event(String title) {
		return Event.builder().hostId("example-host").title(title).timeZone("Europe/Madrid");
	}

	private void writePreviews(LinkedHashMap<String, MailContent> messages) throws Exception {
		Path directory = Files.createDirectories(Path.of("execution-logs", "email-previews"));
		String logo = "gtog-logo-oficial.png";
		try (var content = new ClassPathResource(EmailHtmlRenderer.LOGO_RESOURCE).getInputStream()) {
			Files.copy(content, directory.resolve(logo), StandardCopyOption.REPLACE_EXISTING);
		}
		StringBuilder links = new StringBuilder();
		for (var sample : messages.entrySet()) {
			String name = sample.getKey();
			Files.writeString(directory.resolve(name + ".html"), renderer.render(sample.getValue(), logo));
			Files.writeString(directory.resolve(name + ".txt"), sample.getValue().plainText());
			links.append("<li><a href=\"").append(name).append(".html\">").append(sample.getValue().title())
					.append("</a> · <a href=\"").append(name).append(".txt\">Texto plano</a></li>\n");
		}
		Files.writeString(directory.resolve("index.html"), """
				<!doctype html>
				<html lang="es"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
				<title>GTog · Vistas previas de correos</title>
				<body style="margin:2rem auto;max-width:560px;padding:0 16px;font:16px/1.6 Inter,Arial,sans-serif;background:#f4f1ff;color:#172037">
				<h1>Correos de GTog</h1><p>Vistas del HTML que genera el backend, con datos ficticios y sin envío.</p>
				<ul>%s</ul></body></html>
				""".formatted(links));
	}
}

package com.gtog.event.infrastructure.out.mail;

import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import com.gtog.event.domain.model.EmailDeliveryResult;
import com.gtog.event.domain.model.EmailSendFailureCode;
import com.gtog.event.domain.model.InvitationEmail;
import com.gtog.event.domain.port.out.EmailSenderPort;

public final class SmtpEmailSenderAdapter implements EmailSenderPort {
	private static final Logger log = LoggerFactory.getLogger(SmtpEmailSenderAdapter.class);
	private final JavaMailSender sender;
	private final String from;
	private final io.micrometer.core.instrument.MeterRegistry meters;
	private final EmailHtmlRenderer renderer = new EmailHtmlRenderer();

	public SmtpEmailSenderAdapter(JavaMailSender sender, String from, String fromName, io.micrometer.core.instrument.MeterRegistry meters) {
		this.sender = sender;
		this.meters = meters;
		try {
			InternetAddress address = new InternetAddress(from, fromName.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ").strip(), "UTF-8");
			address.validate();
			this.from = address.toString();
		}
		catch (AddressException | UnsupportedEncodingException exception) {
			throw new IllegalArgumentException("Invalid mail sender configuration");
		}
	}

	@Override
	public EmailDeliveryResult send(InvitationEmail email) {
		try {
			new InternetAddress(email.recipient(), true).validate();
			var mime = sender.createMimeMessage();
			var message = new MimeMessageHelper(mime, MimeMessageHelper.MULTIPART_MODE_RELATED, StandardCharsets.UTF_8.name());
			message.setFrom(from);
			message.setTo(email.recipient());
			message.setSubject(email.subject().replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ").strip());
			message.setText(email.body(), renderer.render(email.content()));
			message.addInline(EmailHtmlRenderer.LOGO_CONTENT_ID, new ClassPathResource(EmailHtmlRenderer.LOGO_RESOURCE), "image/png");
			mime.setHeader("Content-Language", "es");
			mime.setHeader("X-Mailjet-TrackClick", "0");
			mime.setHeader("X-Mailjet-TrackOpen", "0");
			meters.counter("gtog.operational.smtp.attempts").increment();
			String outcome = "failed";
			try {
				sender.send(mime);
				outcome = "accepted";
			} finally {
				meters.counter("gtog.operational.smtp.completed", "outcome", outcome).increment();
			}
			return EmailDeliveryResult.success();
		}
		catch (AddressException exception) {
			logFailure(exception, EmailSendFailureCode.INVALID_RECIPIENT);
			return EmailDeliveryResult.failure(EmailSendFailureCode.INVALID_RECIPIENT);
		}
		catch (MessagingException exception) {
			logFailure(exception, EmailSendFailureCode.PROVIDER_UNAVAILABLE);
			return EmailDeliveryResult.failure(EmailSendFailureCode.PROVIDER_UNAVAILABLE);
		}
		catch (MailException exception) {
			EmailSendFailureCode code = classify(exception, email.recipient(), Collections.newSetFromMap(new IdentityHashMap<>()));
			code = code == null ? EmailSendFailureCode.PROVIDER_UNAVAILABLE : code;
			logFailure(exception, code);
			return EmailDeliveryResult.failure(code);
		}
	}

	private static void logFailure(Exception exception, EmailSendFailureCode code) {
		// Los mensajes, las causas y los objetos SMTP pueden contener direcciones y el enlace privado.
		FailureCategory category = diagnosticCategory(exception, Collections.newSetFromMap(new IdentityHashMap<>()));
		if (category == FailureCategory.UNCLASSIFIED
				&& (code == EmailSendFailureCode.RECIPIENT_REJECTED || code == EmailSendFailureCode.INVALID_RECIPIENT)) {
			category = FailureCategory.RECIPIENT_REJECTED;
		}
		log.warn("SMTP_SEND_FAILED category={} exceptionType={} correlationId={}", category, exception.getClass().getName(), UUID.randomUUID());
	}

	// Solo diagnóstico interno; ni estas categorías ni su prioridad alteran los códigos de la API.
	private enum FailureCategory { SENDER_REJECTED, AUTH_FAILED, TIMEOUT, CONNECTION, RECIPIENT_REJECTED, UNCLASSIFIED }

	private static FailureCategory diagnosticCategory(Throwable exception, Set<Throwable> visited) {
		if (exception == null || !visited.add(exception)) { return FailureCategory.UNCLASSIFIED; }
		FailureCategory category = FailureCategory.UNCLASSIFIED;
		if (isSenderRejection(exception)) { category = FailureCategory.SENDER_REJECTED; }
		else if (exception instanceof MailAuthenticationException || exception instanceof AuthenticationFailedException) { category = FailureCategory.AUTH_FAILED; }
		else if (exception instanceof SocketTimeoutException) { category = FailureCategory.TIMEOUT; }
		else if (exception instanceof java.net.SocketException || exception instanceof java.net.UnknownHostException) { category = FailureCategory.CONNECTION; }
		category = diagnosticPriority(category, diagnosticCategory(exception.getCause(), visited));
		if (exception instanceof MessagingException messaging) {
			category = diagnosticPriority(category, diagnosticCategory(messaging.getNextException(), visited));
		}
		if (exception instanceof MailSendException failed) {
			for (Exception nested : failed.getMessageExceptions()) { category = diagnosticPriority(category, diagnosticCategory(nested, visited)); }
		}
		return category;
	}

	private static FailureCategory diagnosticPriority(FailureCategory first, FailureCategory second) {
		return first.ordinal() <= second.ordinal() ? first : second;
	}

	private static boolean isSenderRejection(Throwable exception) {
		String type = exception.getClass().getName();
		if (type.equals("org.eclipse.angus.mail.smtp.SMTPSenderFailedException")) { return true; }
		if (!type.equals("org.eclipse.angus.mail.smtp.SMTPSendFailedException")) { return false; }
		try {
			Object command = exception.getClass().getMethod("getCommand").invoke(exception);
			return command instanceof String value && value.regionMatches(true, 0, "MAIL FROM", 0, 9);
		}
		catch (ReflectiveOperationException | SecurityException failure) { return false; }
	}

	private static EmailSendFailureCode classify(Throwable exception, String recipient, Set<Throwable> visited) {
		if (exception == null || !visited.add(exception)) { return null; }
		if (exception instanceof MailAuthenticationException || exception instanceof AuthenticationFailedException
				|| exception instanceof ConnectException || exception instanceof SocketTimeoutException) {
			return EmailSendFailureCode.PROVIDER_UNAVAILABLE;
		}
		if (exception instanceof AddressException address) {
			return recipient.equalsIgnoreCase(address.getRef()) ? EmailSendFailureCode.INVALID_RECIPIENT : EmailSendFailureCode.PROVIDER_UNAVAILABLE;
		}
		EmailSendFailureCode result = null;
		if (exception.getClass().getName().equals("org.eclipse.angus.mail.smtp.SMTPAddressFailedException")) {
			result = isExplicitRecipientRejection(exception, recipient) ? EmailSendFailureCode.RECIPIENT_REJECTED : EmailSendFailureCode.PROVIDER_UNAVAILABLE;
		}
		else if (exception.getClass() == SendFailedException.class) {
			var invalid = ((SendFailedException) exception).getInvalidAddresses();
			if (invalid != null && invalid.length > 0) {
				result = invalid.length == 1 && invalid[0] instanceof InternetAddress address && recipient.equalsIgnoreCase(address.getAddress())
						? EmailSendFailureCode.INVALID_RECIPIENT : EmailSendFailureCode.PROVIDER_UNAVAILABLE;
			}
		}
		else if (!(exception instanceof MailSendException) && exception.getClass() != MessagingException.class) {
			// Incluye MAIL FROM, DATA, fin de datos y cualquier 5xx o excepción sin clasificar.
			return EmailSendFailureCode.PROVIDER_UNAVAILABLE;
		}
		result = combine(result, classify(exception.getCause(), recipient, visited));
		if (exception instanceof MessagingException messaging) {
			result = combine(result, classify(messaging.getNextException(), recipient, visited));
		}
		if (exception instanceof MailSendException failed) {
			for (Exception nested : failed.getMessageExceptions()) {
				result = combine(result, classify(nested, recipient, visited));
			}
		}
		return result;
	}

	private static EmailSendFailureCode combine(EmailSendFailureCode first, EmailSendFailureCode second) {
		// Un fallo de proveedor prevalece aunque otra excepción encadenada rechace al destinatario.
		if (first == EmailSendFailureCode.PROVIDER_UNAVAILABLE || second == EmailSendFailureCode.PROVIDER_UNAVAILABLE) {
			return EmailSendFailureCode.PROVIDER_UNAVAILABLE;
		}
		return first == null ? second : first;
	}

	private static boolean isExplicitRecipientRejection(Throwable exception, String recipient) {
		// Angus es dependencia de ejecución. Leer solo su API estructurada, sin añadir dependencias ni leer mensajes.
		try {
			Class<?> type = exception.getClass();
			Object address = type.getMethod("getAddress").invoke(exception);
			Object command = type.getMethod("getCommand").invoke(exception);
			int code = (Integer) type.getMethod("getReturnCode").invoke(exception);
			return address instanceof InternetAddress target && recipient.equalsIgnoreCase(target.getAddress())
					&& command instanceof String smtpCommand && smtpCommand.regionMatches(true, 0, "RCPT TO", 0, 7)
					&& code >= 550 && code <= 553;
		}
		catch (ReflectiveOperationException | ClassCastException | SecurityException failure) {
			return false;
		}
	}
}

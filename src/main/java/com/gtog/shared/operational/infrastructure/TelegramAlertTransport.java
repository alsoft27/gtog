package com.gtog.shared.operational.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

final class TelegramAlertTransport implements OperationalAlerts.Transport {
	private static final Logger LOG = LoggerFactory.getLogger(TelegramAlertTransport.class);
	private static final String PREFIX = "app.operational.telegram.";
	private static final Pattern TOKEN = Pattern.compile("[0-9]{1,20}:[A-Za-z0-9_-]{1,128}");
	private static final Pattern CHAT = Pattern.compile("-?[1-9][0-9]{0,18}");

	private final HttpClient client;
	private final URI endpoint;
	private final String chatId;

	static TelegramAlertTransport configured(Environment environment) {
		if (environment.matchesProfiles("test")) { return null; }
		try {
			String enabled = environment.getProperty(PREFIX + "enabled", "false");
			if ("false".equalsIgnoreCase(enabled)) { return null; }
			String token = environment.getProperty(PREFIX + "token", "");
			String chat = environment.getProperty(PREFIX + "chat-id", "");
			if ("true".equalsIgnoreCase(enabled) && TOKEN.matcher(token).matches() && CHAT.matcher(chat).matches()) {
				var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
						.followRedirects(HttpClient.Redirect.NEVER).build();
				return new TelegramAlertTransport(client, token, chat);
			}
		} catch (RuntimeException failure) {
			// Una configuración externa defectuosa no debe detener el backend.
		}
		LOG.warn("OPERATIONAL_TELEGRAM_CONFIGURATION_INVALID");
		return null;
	}

	TelegramAlertTransport(HttpClient client, String token, String chatId) {
		this.client = client;
		endpoint = URI.create("https://api.telegram.org/bot" + token + "/sendMessage");
		this.chatId = chatId;
	}

	@Override
	public boolean send(String message) throws IOException, InterruptedException {
		String form = "chat_id=" + chatId + "&text=" + URLEncoder.encode(message, StandardCharsets.UTF_8);
		var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
				.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
				.POST(HttpRequest.BodyPublishers.ofString(form)).build();
		var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
		// El código HTTP basta para el diagnóstico local. Se cierra el cuerpo sin leerlo.
		response.body().close();
		int status = response.statusCode();
		return status >= 200 && status < 300;
	}

	@Override
	public void close() { client.shutdownNow(); }
}

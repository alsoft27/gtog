package com.gtog.shared.operational.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(OutputCaptureExtension.class)
class TelegramAlertTransportTest {
	@Test
	void postsUtf8FormToTheFixedEndpointAndClosesEveryResponseBodyWithoutReadingIt() throws Exception {
		var client = mock(HttpClient.class);
		var body = mock(InputStream.class);
		@SuppressWarnings("unchecked")
		HttpResponse<InputStream> response = mock(HttpResponse.class);
		when(client.send(any(), ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any())).thenReturn(response);
		when(response.statusCode()).thenReturn(200, 307, 429);
		when(response.body()).thenReturn(body);
		var request = ArgumentCaptor.forClass(HttpRequest.class);

		try (var transport = new TelegramAlertTransport(client, "42:fake_token", "-123")) {
			assertThat(transport.send("GTog · Protección\nA&B")).isTrue();
			assertThat(transport.send("Alerta")).isFalse();
			assertThat(transport.send("Alerta")).isFalse();
		}

		verify(client, times(3)).send(request.capture(), ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any());
		var first = request.getAllValues().getFirst();
		assertThat(first.uri()).isEqualTo(URI.create("https://api.telegram.org/bot42:fake_token/sendMessage"));
		assertThat(first.method()).isEqualTo("POST");
		assertThat(first.timeout()).contains(Duration.ofSeconds(5));
		assertThat(first.headers().firstValue("Content-Type")).contains("application/x-www-form-urlencoded; charset=UTF-8");
		assertThat(form(first)).isEqualTo("chat_id=-123&text=GTog+%C2%B7+Protecci%C3%B3n%0AA%26B");
		verify(body, times(3)).close();
		verifyNoMoreInteractions(body);
		verify(client).shutdownNow();
	}

	@Test
	void disablesInvalidConfigurationAndNeverCreatesRealTransportInTestProfile(CapturedOutput output) {
		var environment = new MockEnvironment();
		assertThat(TelegramAlertTransport.configured(environment)).isNull();
		environment.setProperty("app.operational.telegram.enabled", "true");
		environment.setProperty("app.operational.telegram.token", "invalid value with secret");
		environment.setProperty("app.operational.telegram.chat-id", "-123456789");
		assertThat(TelegramAlertTransport.configured(environment)).isNull();
		assertThat(output).contains("OPERATIONAL_TELEGRAM_CONFIGURATION_INVALID")
				.doesNotContain("invalid value", "-123456789");

		environment.setActiveProfiles("test");
		environment.setProperty("app.operational.telegram.token", "42:fake_token");
		assertThat(TelegramAlertTransport.configured(environment)).isNull();
	}

	private static String form(HttpRequest request) throws Exception {
		var bytes = new ByteArrayOutputStream();
		var completed = new CompletableFuture<String>();
		request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
			@Override
			public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }

			@Override
			public void onNext(ByteBuffer buffer) {
				byte[] chunk = new byte[buffer.remaining()];
				buffer.get(chunk);
				bytes.writeBytes(chunk);
			}

			@Override
			public void onError(Throwable error) { completed.completeExceptionally(error); }

			@Override
			public void onComplete() { completed.complete(bytes.toString(StandardCharsets.UTF_8)); }
		});
		return completed.get(2, TimeUnit.SECONDS);
	}
}

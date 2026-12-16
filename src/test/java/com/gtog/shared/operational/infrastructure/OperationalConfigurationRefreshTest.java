package com.gtog.shared.operational.infrastructure;

import static com.gtog.shared.operational.Operation.LOGIN;
import static com.gtog.shared.operational.OperationalControlEngine.State.DISABLED;
import static com.gtog.shared.operational.OperationalControlEngine.State.UNCONFIGURED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import com.gtog.shared.operational.OperationalConfigurationReader;
import com.gtog.shared.operational.OperationalConfigurationReader.ReadResult;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalPolicy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class OperationalConfigurationRefreshTest {
	private final OperationalConfigurationReader reader = mock(OperationalConfigurationReader.class);
	private final OperationalControlEngine engine = new OperationalControlEngine(true, () -> 0L, Map.of());
	private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
	private final OperationalConfigurationRefresh refresh = new OperationalConfigurationRefresh(reader, engine,
			new OperationalMetrics(meters, engine), new OperationalAlerts(null, meters, System::nanoTime));

	@Test
	void keepsLastValidManualDisableThroughFailureAndRecoversAfterReconnect() {
		var enabled = LOGIN.defaultPolicy();
		var disabled = new OperationalPolicy(false, true, true, enabled.window(), null);
		when(reader.read()).thenThrow(new IllegalStateException())
				.thenReturn(new ReadResult(Map.of(LOGIN, disabled), Set.of()))
				.thenThrow(new IllegalStateException())
				.thenReturn(new ReadResult(Map.of(), Set.of(LOGIN)))
				.thenReturn(new ReadResult(Map.of(LOGIN, enabled), Set.of()));
		refresh.refresh();
		assertThat(engine.inspect(LOGIN).state()).isEqualTo(UNCONFIGURED);
		refresh.refresh();
		for (int attempt = 0; attempt < 2; attempt++) {
			refresh.refresh();
			assertThat(engine.inspect(LOGIN).state()).isEqualTo(DISABLED);
		}
		refresh.refresh();
		assertThat(engine.admit(LOGIN).admitted()).isTrue();
		verify(reader, times(5)).read();
	}

	@Test
	void skipsConcurrentRefreshAndNeverReadsConfigurationFromAdmission() throws Exception {
		var reading = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		when(reader.read()).thenAnswer(invocation -> {
			reading.countDown();
			if (!release.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Refresh timed out"); }
			return new ReadResult(Map.of(LOGIN, LOGIN.defaultPolicy()), Set.of());
		});
		try (var pool = Executors.newSingleThreadExecutor()) {
			var pending = pool.submit(refresh::refresh);
			try {
				assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();
				refresh.refresh();
				assertThat(engine.admit(LOGIN).status().state()).isEqualTo(UNCONFIGURED);
				verify(reader).read();
			} finally {
				release.countDown();
			}
			pending.get(5, TimeUnit.SECONDS);
		}
		assertThat(engine.admit(LOGIN).admitted()).isTrue();
		verifyNoMoreInteractions(reader);
	}

	@Test
	void startsDedicatedRefreshWithExternalIntervalAndBindsFallbacks() throws Exception {
		var started = new CountDownLatch(1);
		when(reader.read()).thenAnswer(invocation -> {
			assertThat(Thread.currentThread().getName()).startsWith("operational-refresh-");
			started.countDown();
			return new ReadResult(Map.of(), Set.of());
		});
		try (var context = new AnnotationConfigApplicationContext()) {
			context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("operational-test", Map.of(
					"app.operational.refresh-interval", "20s",
					"app.operational.defaults.outbound-email.enabled", "false")));
			context.registerBean(OperationalConfigurationReader.class, () -> reader);
			context.registerBean(io.micrometer.core.instrument.MeterRegistry.class, SimpleMeterRegistry::new);
			context.register(OperationalConfiguration.class, OperationalConfigurationRefresh.class, OperationalMetrics.class);
			context.refresh();
			assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(context.getBean(OperationalControlEngine.class).inspect(com.gtog.shared.operational.Operation.OUTBOUND_EMAIL)
					.state()).isEqualTo(DISABLED);
		}
	}
}

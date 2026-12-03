package com.gtog.user.infrastructure.config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import static org.assertj.core.api.Assertions.*;

class AuthVerificationConfigTest {
	@Test void mailExecutorHasDocumentedDefaultsAndRejectsRatherThanRunningOnTheCaller() throws Exception {
		new ApplicationContextRunner().withUserConfiguration(AuthVerificationConfig.class)
				.withPropertyValues("app.public-base-url=http://localhost:4200")
				.run(context -> {
					assertThat(context).hasNotFailed(); var executor = context.getBean(ThreadPoolTaskExecutor.class);
					assertThat(executor.getCorePoolSize()).isEqualTo(2); assertThat(executor.getMaxPoolSize()).isEqualTo(4);
					assertThat(executor.getThreadPoolExecutor().getQueue().remainingCapacity()).isEqualTo(100);
				});
		CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
		new ApplicationContextRunner().withUserConfiguration(AuthVerificationConfig.class)
				.withPropertyValues("app.public-base-url=http://localhost:4200",
						"app.auth.mail-executor.core-size=1", "app.auth.mail-executor.max-size=1", "app.auth.mail-executor.queue-capacity=1")
				.run(context -> {
					var executor = context.getBean(ThreadPoolTaskExecutor.class);
					try {
						executor.execute(() -> { started.countDown(); try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); } });
						assertThat(started.await(5, TimeUnit.SECONDS)).isTrue(); executor.execute(() -> {});
						assertThatThrownBy(() -> executor.execute(() -> { throw new AssertionError("Must not run on the caller"); })).isInstanceOf(RejectedExecutionException.class);
					} finally { release.countDown(); }
				});
	}
}

package com.gtog.shared.operational.infrastructure;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalPolicy;

import io.micrometer.core.instrument.MeterRegistry;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OperationalConfiguration.Settings.class)
class OperationalConfiguration {
	@Bean
	OperationalControlEngine operationalControlEngine(Environment environment, Settings settings, OperationalAlerts alerts) {
		var overrides = new EnumMap<Operation, OperationalPolicy>(Operation.class);
		settings.defaults().forEach((operation, policy) -> overrides.put(operation, policy.toPolicy(operation)));
		long origin = System.nanoTime();
		return new OperationalControlEngine(environment.matchesProfiles("prod"),
				() -> TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - origin), overrides, alerts::transition);
	}

	@Bean(initMethod = "start")
	OperationalAlerts operationalAlerts(Environment environment, MeterRegistry meters) {
		return new OperationalAlerts(TelegramAlertTransport.configured(environment), meters, System::nanoTime);
	}

	@ConfigurationProperties("app.operational")
	record Settings(@DefaultValue("30s") Duration refreshInterval, Map<Operation, OperationalPolicySettings> defaults) {
		Settings {
			if (refreshInterval.compareTo(Duration.ofSeconds(1)) < 0
					|| refreshInterval.compareTo(Duration.ofMinutes(10)) > 0) {
				throw new IllegalArgumentException("Invalid operational refresh interval");
			}
			defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
		}
	}

	@Configuration(proxyBeanMethods = false)
	@Profile("!test")
	@EnableScheduling
	static class RefreshScheduling {
		private final OperationalConfigurationRefresh refresh;

		RefreshScheduling(OperationalConfigurationRefresh refresh) {
			this.refresh = refresh;
		}

		@Bean(defaultCandidate = false)
		ThreadPoolTaskScheduler operationalRefreshScheduler() {
			var scheduler = new ThreadPoolTaskScheduler();
			scheduler.setPoolSize(1);
			scheduler.setThreadNamePrefix("operational-refresh-");
			return scheduler;
		}

		@Scheduled(fixedDelayString = "${app.operational.refresh-interval:30s}", scheduler = "operationalRefreshScheduler")
		void refresh() { refresh.refresh(); }
	}
}

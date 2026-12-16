package com.gtog.shared.operational.infrastructure;

import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.config.AopConfigUtils;
import org.springframework.aop.support.StaticMethodMatcherPointcutAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.ErrorResponse;

import com.gtog.event.infrastructure.in.web.GuestBatchRequest;
import com.gtog.event.domain.model.EventStorageException;
import com.gtog.event.domain.model.GuestResponseStorageException;
import com.gtog.shared.operational.Operation;
import com.gtog.shared.operational.OperationalControlEngine;
import com.gtog.shared.operational.OperationalPolicy;
import com.gtog.user.infrastructure.in.web.LoginRequest;

import static com.gtog.shared.operational.infrastructure.OperationalMetrics.Boundary.HTTP;
import static com.gtog.shared.operational.infrastructure.OperationalMetrics.Outcome.*;

@Configuration(proxyBeanMethods = false)
class OperationalHttpConfiguration {
	@Bean
	static BeanDefinitionRegistryPostProcessor operationalAutoProxy() {
		return registry -> {
			AopConfigUtils.registerAutoProxyCreatorIfNecessary(registry);
			AopConfigUtils.forceAutoProxyCreatorToUseClassProxying(registry);
		};
	}

	@Bean
	LoginProtection operationalLoginProtection(@Value("${app.operational.login.window-seconds:300}") int window,
			@Value("${app.operational.login.pause-seconds:60}") int pause,
			@Value("${app.operational.login.failures:5}") int failures,
			@Value("${app.operational.login.concurrent:4}") int concurrent,
			@Value("${app.operational.login.capacity:4096}") int capacity) {
		long origin = System.nanoTime();
		return new LoginProtection(() -> TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - origin),
				window, pause, failures, concurrent, capacity);
	}

	@Bean
	@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
	static StaticMethodMatcherPointcutAdvisor operationalAdvisor(ObjectProvider<OperationalControlEngine> engine,
			ObjectProvider<OperationalMetrics> metrics, ObjectProvider<LoginProtection> login) {
		MethodInterceptor advice = invocation -> intercept(engine.getObject(), metrics.getObject(), login.getObject(), invocation);
		return new StaticMethodMatcherPointcutAdvisor(advice) {
			@Override public boolean matches(Method method, Class<?> targetClass) {
				return method.isAnnotationPresent(OperationalControl.class);
			}
		};
	}

	private static Object intercept(OperationalControlEngine engine, OperationalMetrics metrics,
			LoginProtection login, MethodInvocation invocation) throws Throwable {
		var operation = invocation.getMethod().getAnnotation(OperationalControl.class).value();
		int units = 1;
		if (operation == Operation.GUEST_BATCH_ADDITION) {
			var guests = ((GuestBatchRequest) invocation.getArguments()[1]).guests();
			if (guests != null) { units = Math.clamp(guests.size(), 1, OperationalPolicy.MAX_UNITS); }
		}
		metrics.received(operation, HTTP);
		var decision = engine.admit(operation, units);
		metrics.transitions(operation, decision.status());
		if (!decision.admitted()) {
			var reason = OperationalMailAdapter.reason(decision.status());
			metrics.rejected(operation, HTTP, reason);
			throw reason == OperationalMetrics.Reason.CAPACITY
					? OperationalRejection.limited(decision.retryAfterSeconds()) : OperationalRejection.unavailable();
		}
		LoginProtection.Permit permit = null;
		if (operation == Operation.LOGIN) {
			try {
				permit = login.acquire(((LoginRequest) invocation.getArguments()[0]).email());
			} catch (OperationalRejection denied) {
				metrics.rejected(operation, HTTP, OperationalMetrics.Reason.LOGIN_GUARD);
				throw denied;
			}
		}
		var outcome = TECHNICAL_ERROR;
		var loginResult = LoginProtection.Result.TECHNICAL_ERROR;
		try {
			metrics.admitted(operation, HTTP);
			var result = invocation.proceed();
			outcome = result instanceof ResponseEntity<?> response ? outcome(response.getStatusCode()) : SUCCESS;
			loginResult = LoginProtection.Result.SUCCESS;
			return result;
		} catch (BadCredentialsException badCredentials) {
			outcome = BUSINESS_REJECTION;
			loginResult = LoginProtection.Result.INVALID_CREDENTIALS;
			throw badCredentials;
		} catch (Throwable failure) {
			if (failure instanceof ErrorResponse error) { outcome = outcome(error.getStatusCode()); }
			else if (!(failure instanceof EventStorageException || failure instanceof GuestResponseStorageException)
					&& failure.getClass().getPackageName().contains(".domain.")) {
				outcome = BUSINESS_REJECTION;
			}
			throw failure;
		} finally {
			if (permit != null) { permit.finish(loginResult); }
			metrics.completed(operation, HTTP, outcome);
		}
	}

	private static OperationalMetrics.Outcome outcome(HttpStatusCode status) {
		if (status.is5xxServerError()) { return TECHNICAL_ERROR; }
		return status.is4xxClientError() ? BUSINESS_REJECTION : SUCCESS;
	}
}

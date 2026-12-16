package com.gtog.shared.operational;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

import com.gtog.shared.operational.OperationalPolicy.Window;

public final class OperationalControlEngine {
	public enum State { UNCONFIGURED, DISABLED, NORMAL, PROTECTED }
	public enum Level { NORMAL, WARNING, CRITICAL }
	public enum Transition { ENABLED, DISABLED, UNCONFIGURED, WARNING, CRITICAL, NORMALIZED, PROTECTION_STARTED, PROTECTION_ENDED }

	public record Status(State state, Level level, long attempted, long admitted, List<Transition> transitions) {
		public Status {
			transitions = List.copyOf(transitions);
		}
	}
	public record Decision(boolean admitted, Long retryAfterSeconds, Status status) {}

	private final boolean production;
	private final LongSupplier seconds;
	private final Map<Operation, OperationalPolicy> fallbacks;
	private final BiConsumer<Operation, Transition> alertTransition;
	private final Map<Operation, History> operations = new EnumMap<>(Operation.class);
	private volatile Map<Operation, OperationalPolicy> configuration = Map.of();

	public OperationalControlEngine(boolean production, LongSupplier seconds, Map<Operation, OperationalPolicy> overrides) {
		this(production, seconds, overrides, (operation, transition) -> {});
	}

	public OperationalControlEngine(boolean production, LongSupplier seconds, Map<Operation, OperationalPolicy> overrides,
			BiConsumer<Operation, Transition> alertTransition) {
		this.production = production;
		this.seconds = Objects.requireNonNull(seconds);
		this.alertTransition = Objects.requireNonNull(alertTransition);
		var defaults = new EnumMap<Operation, OperationalPolicy>(Operation.class);
		for (var operation : Operation.values()) {
			defaults.put(operation, operation.defaultPolicy());
			operations.put(operation, new History());
		}
		overrides.forEach(OperationalControlEngine::validateType);
		defaults.putAll(overrides);
		fallbacks = Map.copyOf(defaults);
	}

	public synchronized void update(Map<Operation, OperationalPolicy> valid) {
		var next = new EnumMap<Operation, OperationalPolicy>(Operation.class);
		next.putAll(configuration);
		valid.forEach(OperationalControlEngine::validateType);
		next.putAll(valid);
		configuration = Map.copyOf(next);
	}

	public Decision admit(Operation operation) {
		return admit(operation, 1);
	}

	public Decision admit(Operation operation, int units) {
		if (units < 1 || units > OperationalPolicy.MAX_UNITS) {
			throw new IllegalArgumentException("Invalid operational weight");
		}
		return evaluate(operation, units);
	}

	public Status inspect(Operation operation) {
		return evaluate(operation, 0).status();
	}

	public boolean enabled(Operation operation) {
		var snapshot = configuration;
		return restriction(operation, snapshot) == null;
	}

	public boolean requiresExplicitConfiguration() { return production; }

	private State restriction(Operation operation, Map<Operation, OperationalPolicy> snapshot) {
		if (operation.sendsEmail()) {
			var global = restriction(Operation.OUTBOUND_EMAIL, snapshot);
			if (global != null) { return global; }
		}
		var policy = effectivePolicy(operation, snapshot);
		return policy == null ? State.UNCONFIGURED : policy.enabled() ? null : State.DISABLED;
	}

	private Decision evaluate(Operation operation, int units) {
		var history = operations.get(operation);
		synchronized (history) {
			long now = seconds.getAsLong();
			var snapshot = configuration;
			var policy = effectivePolicy(operation, snapshot);
			var previousLevel = history.previousLevel;
			var decision = history.evaluate(now, policy, restriction(operation, snapshot), units);
			if (policy != null && policy.notificationsEnabled()) {
				for (var transition : decision.status().transitions()) {
					switch (transition) {
						case WARNING -> {
							if (previousLevel == Level.NORMAL) { alertTransition.accept(operation, transition); }
						}
						case CRITICAL, PROTECTION_STARTED, PROTECTION_ENDED -> alertTransition.accept(operation, transition);
						default -> {}
					}
				}
			}
			return decision;
		}
	}

	private OperationalPolicy effectivePolicy(Operation operation, Map<Operation, OperationalPolicy> snapshot) {
		var policy = snapshot.get(operation);
		if (policy == null && !production) {
			return fallbacks.get(operation);
		}
		return policy;
	}

	private static void validateType(Operation operation, OperationalPolicy policy) {
		if (operation.switchOnly() != (policy.window() == null)) {
			throw new IllegalArgumentException("Policy does not match operational control type");
		}
	}

	private static final class History {
		private final ArrayDeque<Bucket> buckets = new ArrayDeque<>();
		private long countedAt = Long.MIN_VALUE;
		private int countedWindow;
		private long attempted;
		private long admitted;
		private Long protectedUntil;
		private long rearmAt = Long.MIN_VALUE;
		private State previousState;
		private Level previousLevel = Level.NORMAL;

		Decision evaluate(long now, OperationalPolicy policy, State restriction, int units) {
			var transitions = new ArrayList<Transition>();
			if (protectedUntil != null && (now >= protectedUntil || policy == null || policy.protection() == null)) {
				protectedUntil = null;
				transitions.add(Transition.PROTECTION_ENDED);
			}
			var window = policy == null ? null : policy.window();
			if (window != null) { count(now, window.seconds()); }
			if (restriction != null) {
				return decision(false, null, restriction, Level.NORMAL, transitions);
			}
			if (window == null) { return decision(units > 0, null, State.NORMAL, Level.NORMAL, transitions); }

			if (units > 0) {
				currentBucket(now).attempted += units;
				attempted += units;
			}
			if (units > 0 && policy.protection() != null && protectedUntil == null && now >= rearmAt
					&& attempted >= window.criticalThreshold()) {
				protectedUntil = now + policy.protection().cooldownSeconds();
				rearmAt = protectedUntil + window.seconds();
				transitions.add(Transition.PROTECTION_STARTED);
			}
			var state = protectedUntil == null ? State.NORMAL : State.PROTECTED;
			Integer maximum = protectedUntil == null ? window.maxAccepted() : Integer.valueOf(policy.protection().maxAccepted());
			boolean allow = units > 0 && (maximum == null || admitted + units <= maximum);
			if (allow) {
				currentBucket(now).admitted += units;
				admitted += units;
			}
			Long retry = units > 0 && !allow ? retryAfter(now, window, maximum, units) : null;
			var level = policy.monitoringEnabled() ? level(window) : Level.NORMAL;
			return decision(allow, retry, state, level, transitions);
		}

		private void count(long now, int window) {
			if (countedAt == now && countedWindow == window) { return; }
			while (!buckets.isEmpty() && buckets.getFirst().second <= now - OperationalPolicy.MAX_WINDOW_SECONDS) {
				buckets.removeFirst();
			}
			attempted = admitted = 0;
			for (var bucket : buckets) {
				if (bucket.second > now - window) {
					attempted += bucket.attempted;
					admitted += bucket.admitted;
				}
			}
			countedAt = now;
			countedWindow = window;
		}

		private Bucket currentBucket(long now) {
			if (buckets.isEmpty() || buckets.getLast().second != now) { buckets.addLast(new Bucket(now)); }
			return buckets.getLast();
		}

		private Long retryAfter(long now, Window window, int maximum, int units) {
			Long retry = protectedUntil == null ? null : protectedUntil - now;
			if (units > maximum) { return retry; }
			long remaining = admitted;
			for (var bucket : buckets) {
				if (bucket.second <= now - window.seconds()) { continue; }
				remaining -= bucket.admitted;
				if (remaining + units <= maximum) {
					long release = bucket.second + window.seconds() - now;
					return retry == null ? release : Math.min(retry, release);
				}
			}
			return retry;
		}

		private Level level(Window window) {
			if (attempted >= window.criticalThreshold()) { return Level.CRITICAL; }
			return attempted >= window.warningThreshold() ? Level.WARNING : Level.NORMAL;
		}

		private Decision decision(boolean allow, Long retry, State state, Level level, List<Transition> transitions) {
			if (state != previousState) {
				switch (state) {
					case UNCONFIGURED -> transitions.add(Transition.UNCONFIGURED);
					case DISABLED -> transitions.add(Transition.DISABLED);
					case NORMAL, PROTECTED -> {
						if (previousState == State.DISABLED || previousState == State.UNCONFIGURED) {
							transitions.add(Transition.ENABLED);
						}
					}
				}
			}
			if (level != previousLevel) {
				transitions.add(switch (level) {
					case WARNING -> Transition.WARNING;
					case CRITICAL -> Transition.CRITICAL;
					case NORMAL -> Transition.NORMALIZED;
				});
			}
			previousState = state;
			previousLevel = level;
			return new Decision(allow, retry, new Status(state, level, attempted, admitted, transitions));
		}
	}

	private static final class Bucket {
		private final long second;
		private long attempted;
		private long admitted;

		Bucket(long second) { this.second = second; }
	}
}

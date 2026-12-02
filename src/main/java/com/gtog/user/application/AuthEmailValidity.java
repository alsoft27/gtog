package com.gtog.user.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

final class AuthEmailValidity {
	private AuthEmailValidity() {}

	static String describe(Duration ttl) {
		List<String> parts = new ArrayList<>();
		add(parts, ttl.toDays(), "día", "días");
		add(parts, ttl.toHoursPart(), "hora", "horas");
		add(parts, ttl.toMinutesPart(), "minuto", "minutos");
		BigDecimal seconds = BigDecimal.valueOf(ttl.toSecondsPart()).add(BigDecimal.valueOf(ttl.toNanosPart(), 9));
		if (seconds.signum() != 0 || parts.isEmpty()) {
			parts.add(seconds.stripTrailingZeros().toPlainString().replace('.', ',')
					+ (seconds.compareTo(BigDecimal.ONE) == 0 ? " segundo" : " segundos"));
		}
		return "Vigencia del enlace: " + String.join(", ", parts) + " desde la emisión.";
	}

	private static void add(List<String> parts, long amount, String singular, String plural) {
		if (amount > 0) { parts.add(amount + " " + (amount == 1 ? singular : plural)); }
	}
}

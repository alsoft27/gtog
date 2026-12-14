package com.gtog.shared.config;

import java.net.URI;

import com.mongodb.ConnectionString;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/** Valida las propiedades efectivas antes de crear el contexto y los clientes externos. */
public class DeploymentEnvironmentValidator implements EnvironmentPostProcessor, Ordered {

	@Override
	public int getOrder() {
		return ConfigDataEnvironmentPostProcessor.ORDER + 1;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		boolean production = environment.matchesProfiles("prod");
		boolean test = environment.matchesProfiles("test");
		boolean development = environment.matchesProfiles("dev");
		boolean local = environment.matchesProfiles("local");
		if ((production && (test || development || local)) || (test && development)) {
			throw new IllegalStateException("Incompatible GTog profiles. Use dev, test or prod as the environment.");
		}
		if (!(production || test || development || local)) {
			throw new IllegalStateException("GTog requires a dev, test or prod environment.");
		}

		Binder properties = Binder.get(environment);
		String database = production ? "gtog_prod" : test ? "gtog_test" : "gtog_dev";
		if (!database.equals(required(properties, "spring.mongodb.database"))) {
			throw new IllegalStateException("spring.mongodb.database does not match the GTog environment.");
		}
		String uriValue = required(properties, "spring.mongodb.uri");
		ConnectionString connection;
		try {
			connection = new ConnectionString(uriValue);
		} catch (RuntimeException exception) {
			throw new IllegalStateException("Invalid spring.mongodb.uri (MONGODB_URI).");
		}
		String uriDatabase = connection.getDatabase();
		if (uriDatabase != null && !database.equals(uriDatabase)) {
			throw new IllegalStateException("The database in spring.mongodb.uri does not match the GTog environment.");
		}

		if (production) {
			validateHttps(properties, "app.public-base-url", false);
			validateHttps(properties, "app.cors.allowed-origin", true);
			required(properties, "app.mail.from");
			required(properties, "spring.mail.username");
			required(properties, "spring.mail.password");
		}
	}

	private static String required(Binder properties, String name) {
		String value;
		try {
			value = properties.bind(name, String.class).orElse("");
		} catch (RuntimeException exception) {
			throw new IllegalStateException("Invalid GTog configuration property: " + name);
		}
		if (value.isBlank()) {
			throw new IllegalStateException("Missing GTog configuration property: " + name);
		}
		return value;
	}

	private static void validateHttps(Binder properties, String name, boolean originOnly) {
		String value = required(properties, name);
		try {
			URI uri = URI.create(value);
			if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
					&& uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
					&& (!originOnly || uri.getRawPath().isEmpty())) {
				return;
			}
		} catch (IllegalArgumentException exception) {
			// El mensaje de URI puede contener el valor configurado.
		}
		throw new IllegalStateException("Invalid HTTPS configuration for " + name);
	}
}

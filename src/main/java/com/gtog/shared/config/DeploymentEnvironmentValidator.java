package com.gtog.shared.config;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.mongodb.ConnectionString;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.origin.OriginLookup;
import org.springframework.boot.origin.TextResourceOrigin;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.util.ResourceUtils;

/** Valida las propiedades efectivas antes de crear el contexto y los clientes externos. */
public class DeploymentEnvironmentValidator implements EnvironmentPostProcessor, Ordered {

	private static final String ADDITIONAL_LOCATION = "spring.config.additional-location";
	private static final List<String> EXTERNAL_PROPERTIES = List.of("spring.mongodb.database", "spring.mongodb.uri",
			"app.public-base-url", "app.cors.allowed-origin");

	private static final Map<String, Object> PRODUCTION_CONTROLS = Map.ofEntries(
			Map.entry("server.forward-headers-strategy", "none"),
			Map.entry("server.servlet.session.cookie.secure", true),
			Map.entry("server.servlet.session.cookie.http-only", true),
			Map.entry("server.servlet.session.cookie.same-site", "lax"),
			Map.entry("app.join.cookie-secure", true),
			Map.entry("app.join.cookie-same-site", "Lax"),
			Map.entry("springdoc.api-docs.enabled", false),
			Map.entry("springdoc.swagger-ui.enabled", false),
			Map.entry("spring.web.error.include-stacktrace", "never"),
			Map.entry("spring.web.error.include-exception", false),
			Map.entry("spring.web.error.include-message", "never"),
			Map.entry("spring.web.error.include-binding-errors", "never"),
			Map.entry("management.endpoint.health.show-details", "never"),
			Map.entry("management.endpoint.health.show-components", "never"),
			Map.entry("management.health.mail.enabled", false),
			Map.entry("management.health.mongodb.enabled", false),
			Map.entry("spring.jmx.enabled", false),
			Map.entry("spring.mail.test-connection", false),
			Map.entry("server.shutdown", "graceful"));

	private static final Map<String, String> MAIL_CONTROLS = Map.of(
			"mail.smtp.auth", "true",
			"mail.smtp.starttls.enable", "true",
			"mail.smtp.starttls.required", "true",
			"mail.debug", "false");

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

		PropertySource<?> systemEnvironment = environment.getPropertySources()
				.get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		boolean container = systemEnvironment != null
				&& Boolean.parseBoolean(String.valueOf(systemEnvironment.getProperty("GTOG_REQUIRE_EXTERNAL_CONFIG")));
		if (container) {
			requireExplicitDeploymentProfile(environment, systemEnvironment);
		}

		Binder properties = Binder.get(environment);
		if (container || production) {
			requireExternalConfiguration(environment, properties);
		}
		if (production) {
			applyProductionControls(environment, properties);
		}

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

		if (container || production) {
			validateUrl(properties, "app.public-base-url", production, false);
			validateUrl(properties, "app.cors.allowed-origin", production, true);
		}
		if (production) {
			required(properties, "app.mail.from");
			required(properties, "spring.mail.username");
			required(properties, "spring.mail.password");
		}
	}

	private static void requireExplicitDeploymentProfile(ConfigurableEnvironment environment, PropertySource<?> systemEnvironment) {
		Object requested = systemEnvironment.getProperty("SPRING_PROFILES_ACTIVE");
		if (!(requested instanceof String profile) || (!profile.equals("dev") && !profile.equals("prod"))
				|| !Arrays.equals(environment.getActiveProfiles(), new String[] {profile})) {
			throw new IllegalStateException("The GTog image requires SPRING_PROFILES_ACTIVE=dev or prod as its only active profile.");
		}
	}

	private static void requireExternalConfiguration(ConfigurableEnvironment environment, Binder properties) {
		Path file = requiredExternalFile(required(properties, ADDITIONAL_LOCATION));
		// El origen se comprueba por separado del valor efectivo, que puede venir de una fuente de mayor prioridad.
		for (String key : EXTERNAL_PROPERTIES) {
			boolean supplied = false;
			for (PropertySource<?> source : environment.getPropertySources()) {
				if (source.getProperty(key) instanceof String value && !value.isBlank()
						&& OriginLookup.getOrigin(source, key) instanceof TextResourceOrigin origin
						&& isFromFile(origin, file)) {
					supplied = true;
					break;
				}
			}
			if (!supplied) {
				throw new IllegalStateException("The required GTog configuration file must be loaded and define " + key + ".");
			}
		}
	}

	private static Path requiredExternalFile(String location) {
		if (location.startsWith("file:/") && location.endsWith(".properties")
				&& location.indexOf(',') == -1 && location.indexOf(';') == -1
				&& location.indexOf('*') == -1 && location.indexOf('[') == -1) {
			try {
				Path path = ResourceUtils.getFile(location).toPath();
				if (path.isAbsolute()) { return path.normalize(); }
			} catch (IOException | IllegalArgumentException exception) {
				// El valor de ubicación no forma parte del diagnóstico.
			}
		}
		throw new IllegalStateException("spring.config.additional-location must identify one required absolute properties file.");
	}

	private static boolean isFromFile(TextResourceOrigin origin, Path file) {
		try {
			return origin.getResource() != null && origin.getResource().isFile()
					&& file.equals(origin.getResource().getFile().toPath().toAbsolutePath().normalize());
		} catch (IOException exception) {
			return false;
		}
	}

	private static void applyProductionControls(ConfigurableEnvironment environment, Binder properties) {
		environment.getPropertySources().addLast(new MapPropertySource("gtogProductionControls", PRODUCTION_CONTROLS));
		PRODUCTION_CONTROLS.forEach((name, expected) ->
				requireSafe(String.valueOf(expected).equalsIgnoreCase(required(properties, name)), name));

		// Tomcat también instala su válvula si se configura directamente cualquiera de estas cabeceras.
		for (String name : List.of("server.tomcat.remoteip.protocol-header", "server.tomcat.remoteip.remote-ip-header")) {
			requireSafe(configured(properties, name, Bindable.of(String.class), "").isBlank(), name);
		}

		String included = "management.endpoints.web.exposure.include";
		var includedEndpoints = configured(properties, included, Bindable.listOf(String.class), List.of());
		requireSafe(includedEndpoints.size() == 1 && includedEndpoints.getFirst().equalsIgnoreCase("health"), included);
		String excluded = "management.endpoints.web.exposure.exclude";
		requireSafe(configured(properties, excluded, Bindable.listOf(String.class), List.of()).stream()
				.noneMatch(endpoint -> endpoint.equalsIgnoreCase("health") || endpoint.equals("*")), excluded);
		String healthAccess = "management.endpoint.health.access";
		String defaultAccess = "management.endpoints.access.default";
		String effectiveAccessProperty = configured(properties, healthAccess, Bindable.of(String.class), "").isBlank()
				? defaultAccess : healthAccess;
		requireSafe(!configured(properties, effectiveAccessProperty, Bindable.of(String.class), "")
				.equalsIgnoreCase("none"), effectiveAccessProperty);
		String maximumAccess = "management.endpoints.access.max-permitted";
		requireSafe(!configured(properties, maximumAccess, Bindable.of(String.class), "")
				.equalsIgnoreCase("none"), maximumAccess);

		var mailProperties = configured(properties, "spring.mail.properties",
				Bindable.mapOf(String.class, String.class), Map.of());
		MAIL_CONTROLS.forEach((key, expected) ->
				requireSafe(expected.equalsIgnoreCase(mailProperties.get(key)), "spring.mail.properties." + key));
	}

	private static void requireSafe(boolean valid, String name) {
		if (!valid) {
			throw new IllegalStateException("Unsafe GTog production configuration property: " + name);
		}
	}

	private static String required(Binder properties, String name) {
		String value = configured(properties, name, Bindable.of(String.class), "");
		if (value.isBlank()) {
			throw new IllegalStateException("Missing GTog configuration property: " + name);
		}
		return value;
	}

	private static <T> T configured(Binder properties, String name, Bindable<T> target, T fallback) {
		try {
			return properties.bind(name, target).orElse(fallback);
		} catch (RuntimeException exception) {
			throw new IllegalStateException("Invalid GTog configuration property: " + name);
		}
	}

	private static void validateUrl(Binder properties, String name, boolean httpsRequired, boolean originOnly) {
		String value = required(properties, name);
		try {
			URI uri = URI.create(value);
			boolean validScheme = "https".equalsIgnoreCase(uri.getScheme())
					|| (!httpsRequired && "http".equalsIgnoreCase(uri.getScheme()));
			if (validScheme && uri.getHost() != null && uri.getUserInfo() == null
					&& uri.getQuery() == null && uri.getFragment() == null
					&& (!originOnly || uri.getRawPath().isEmpty())) {
				return;
			}
		} catch (IllegalArgumentException exception) {
			// El mensaje de URI puede contener el valor configurado.
		}
		throw new IllegalStateException((httpsRequired ? "Invalid HTTPS configuration for " : "Invalid HTTP configuration for ") + name);
	}
}

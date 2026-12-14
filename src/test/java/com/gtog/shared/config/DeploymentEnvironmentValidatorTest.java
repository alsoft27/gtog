package com.gtog.shared.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.config.ConfigDataResourceNotFoundException;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeploymentEnvironmentValidatorTest {
	private static final String URI = "mongodb://fixture:synthetic-secret@127.0.0.1/?authSource=gtog_dev";
	private final DeploymentEnvironmentValidator validator = new DeploymentEnvironmentValidator();
	@TempDir Path tempDir;

	@ParameterizedTest
	@CsvSource(value = {"''|gtog_dev|false", "local|gtog_dev|true", "'dev,local'|gtog_dev|true",
			"test|gtog_test|false", "'test,local'|gtog_test|true", "prod|gtog_prod|false"}, delimiter = '|')
	void resolvesTheDatabaseAndSwaggerForEachSupportedProfile(String profiles, String database, boolean swagger) {
		var environment = environment(profiles, productionVariables());
		validator.postProcessEnvironment(environment, null);
		assertThat(environment.getProperty("spring.mongodb.database")).isEqualTo(database);
		assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class)).isEqualTo(swagger);
		assertThat(environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isEqualTo(swagger);
	}

	@ParameterizedTest
	@ValueSource(strings = {"dev,test", "test,dev", "prod,dev", "prod,test", "local,prod"})
	void rejectsIncompatibleProfiles(String profiles) {
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment(profiles, productionVariables()), null))
				.isInstanceOf(IllegalStateException.class).hasMessageStartingWith("Incompatible GTog profiles");
	}

	@ParameterizedTest
	@ValueSource(strings = {"MONGODB_URI", "MAILJET_API_KEY", "MAILJET_SECRET_KEY", "MAIL_FROM",
			"PUBLIC_BASE_URL", "APP_CORS_ALLOWED_ORIGIN"})
	void refusesToStartProductionWithMissingConfiguration(String variable) {
		var variables = productionVariables();
		variables.remove(variable);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("prod", variables), null))
				.isInstanceOf(IllegalStateException.class).hasMessageStartingWith("Missing GTog configuration property");
	}

	@ParameterizedTest
	@CsvSource({"test,gtog_dev", "test,gtog_prod", "prod,gtog_dev", "prod,gtog_test"})
	void rejectsADatabaseOverrideFromTheEnvironment(String profile, String database) {
		var variables = productionVariables();
		variables.put("SPRING_MONGODB_DATABASE", database);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment(profile, variables), null))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("spring.mongodb.database");
	}

	@ParameterizedTest
	@CsvSource({"test,gtog_dev", "test,gtog_prod", "prod,gtog_dev", "prod,gtog_test"})
	void rejectsTheApplicationDatabaseInTheUriEvenWhenThePropertyIsCorrect(String profile, String database) {
		var variables = productionVariables();
		var environment = environment(profile, variables);
		environment.getPropertySources().addFirst(new MapPropertySource("commandLineFixture",
				Map.of("spring.mongodb.uri", "mongodb://fixture:synthetic-secret@127.0.0.1/" + database)));
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment, null))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("database in spring.mongodb.uri")
				.hasMessageNotContaining("synthetic-secret").hasNoCause();
	}

	@Test
	void allowsTheCorrectExplicitDatabaseAndAnIndependentAuthenticationSource() {
		var variables = productionVariables();
		variables.put("MONGODB_URI", "mongodb://fixture:synthetic-secret@127.0.0.1/gtog_prod?authSource=admin");
		validator.postProcessEnvironment(environment("prod", variables), null);
	}

	@Test
	void omitsTheConnectionStringAndItsCauseFromConfigurationErrors() {
		var variables = productionVariables();
		variables.put("MONGODB_URI", "mongodb://fixture:synthetic-secret@127.0.0.1:invalid/gtog_test");
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("test", variables), null))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("spring.mongodb.uri")
				.hasMessageNotContaining("synthetic-secret").hasNoCause();
	}

	@ParameterizedTest
	@CsvSource({"PUBLIC_BASE_URL,http://localhost:4200", "PUBLIC_BASE_URL,https://user:secret@example.invalid",
			"APP_CORS_ALLOWED_ORIGIN,*", "APP_CORS_ALLOWED_ORIGIN,https://gtog.example.invalid/path"})
	void requiresHttpsAndASingleCorsOrigin(String property, String value) {
		var variables = productionVariables();
		variables.put(property, value);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("prod", variables), null))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("Invalid HTTPS configuration")
				.hasMessageNotContaining(value).hasNoCause();
	}

	@ParameterizedTest
	@CsvSource({"dev,gtog_dev", "prod,gtog_prod"})
	void loadsTheRequiredFileForBothExplicitContainerProfiles(String profile, String database) throws IOException {
		var variables = containerVariables(profile);
		var external = externalFile(database, "logging.level.root=WARN\nspring.lifecycle.timeout-per-shutdown-phase=45s\n");
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", external.toUri().toString());
		variables.put("SPRING_MONGODB_DATABASE", database);
		variables.put("PUBLIC_BASE_URL", "https://override.example.invalid");
		var environment = environment("", variables);
		validator.postProcessEnvironment(environment, null);
		assertThat(environment.getProperty("spring.mongodb.database")).isEqualTo(database);
		assertThat(environment.getProperty("app.public-base-url")).isEqualTo("https://override.example.invalid");
		assertThat(environment.getProperty("logging.level.root")).isEqualTo("WARN");
		assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("45s");
		variables.put("SPRING_MONGODB_DATABASE", profile.equals("prod") ? "gtog_dev" : "gtog_prod");
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("spring.mongodb.database");
	}

	@ParameterizedTest
	@ValueSource(strings = {"dev", "prod"})
	void rejectsBothContainerProfilesWithoutAnExternalLocation(String profile) {
		var variables = containerVariables(profile);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("spring.config.additional-location");
	}

	@ParameterizedTest
	@ValueSource(strings = {"dev", "prod"})
	void rejectsBothContainerProfilesWhenTheFileDoesNotExist(String profile) {
		var variables = containerVariables(profile);
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", tempDir.resolve("absent.properties").toUri().toString());
		assertThatThrownBy(() -> environment("", variables)).isInstanceOf(ConfigDataResourceNotFoundException.class);
		variables.put("SPRING_CONFIG_ON_NOT_FOUND", "ignore");
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("must be loaded");
	}

	@Test
	void rejectsProdOutsideTheContainerWhenNoLocationIsProvided() {
		var variables = productionVariables();
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", "");
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("prod", variables), null))
				.hasMessageContaining("spring.config.additional-location");
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "test", "local", "dev,local", "prod,dev"})
	void requiresExactlyOneExplicitContainerDeploymentProfile(String profile) {
		var variables = containerVariables(profile);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.isInstanceOf(IllegalStateException.class).hasMessageMatching(".*(only active profile|Incompatible GTog profiles).*");
	}

	@Test
	void refusesToSelectTheContainerProfileFromTheMountedFile() throws IOException {
		var variables = containerVariables("");
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION",
				externalFile("gtog_dev", "spring.profiles.active=dev\n").toUri().toString());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("SPRING_PROFILES_ACTIVE");
	}

	@Test
	void rejectsAFileThatExistsButHasNoActiveConfigurationDocument() throws IOException {
		var variables = containerVariables("dev");
		var external = externalFile("gtog_dev", "");
		Files.writeString(external, "spring.config.activate.on-profile=prod\n" + Files.readString(external));
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", external.toUri().toString());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("must be loaded");
	}

	@Test
	void rejectsAContainerLocationMarkedOptionalEvenWhenItExists() throws IOException {
		var variables = containerVariables("dev");
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", "optional:" + externalFile("gtog_dev", "").toUri());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("required absolute properties file");
	}

	@ParameterizedTest
	@ValueSource(strings = {"spring.mongodb.uri", "spring.mongodb.database", "app.public-base-url", "app.cors.allowed-origin"})
	void refusesToReplaceARequiredFilePropertyWithAnEnvironmentOverride(String missing) throws IOException {
		var variables = containerVariables("dev");
		var external = externalFile("gtog_dev", "");
		Files.writeString(external, Files.readString(external).replaceAll("(?m)^" + java.util.regex.Pattern.quote(missing) + "=.*\n", ""));
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", external.toUri().toString());
		variables.put("SPRING_MONGODB_DATABASE", "gtog_dev");
		variables.put("SPRING_MONGODB_URI", URI);
		variables.put("APP_PUBLIC_BASE_URL", "https://override.example.invalid");
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("must be loaded and define " + missing);
	}

	@ParameterizedTest
	@CsvSource({"dev,gtog_prod", "prod,gtog_dev"})
	void rejectsTheOtherDatabaseInContainerConfiguration(String profile, String otherDatabase) throws IOException {
		var variables = containerVariables(profile);
		String database = profile.equals("prod") ? "gtog_prod" : "gtog_dev";
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", externalFile(otherDatabase, "").toUri().toString());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("spring.mongodb.database");
		variables.put("SPRING_MONGODB_DATABASE", database);
		variables.put("MONGODB_URI", "mongodb://127.0.0.1/" + otherDatabase);
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("database in spring.mongodb.uri");
	}

	@ParameterizedTest
	@CsvSource({"server.servlet.session.cookie.secure,false", "app.join.cookie-secure,false",
			"springdoc.api-docs.enabled,true", "management.endpoint.health.show-details,always",
			"management.endpoints.web.exposure.include,*", "spring.web.error.include-stacktrace,always",
			"spring.mail.properties.mail.smtp.starttls.required,false", "server.shutdown,immediate",
			"server.forward-headers-strategy,framework", "server.tomcat.remoteip.protocol-header,X-Forwarded-Proto",
			"server.tomcat.remoteip.remote-ip-header,X-Forwarded-For", "management.endpoints.web.exposure.exclude,health",
			"management.endpoint.health.access,none", "management.endpoints.access.default,none"})
	void refusesToWeakenProductionControlsFromExternalConfiguration(String property, String value) throws IOException {
		var variables = containerVariables("prod");
		var external = externalFile("gtog_prod", property + "=" + value + "\n");
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", external.toUri().toString());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining("Unsafe GTog production configuration property: " + property);
	}

	@ParameterizedTest
	@CsvSource({"SPRINGDOC_SWAGGER_UI_ENABLED,true,springdoc.swagger-ui.enabled",
			"MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE_0,env,management.endpoints.web.exposure.include",
			"SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_REQUIRED,false,spring.mail.properties.mail.smtp.starttls.required"})
	void refusesToWeakenProductionControlsFromAnEnvironmentOverride(String variable, String value, String property) throws IOException {
		var variables = containerVariables("prod");
		variables.put(variable, value);
		variables.put("SPRING_CONFIG_ADDITIONAL_LOCATION", externalFile("gtog_prod", "").toUri().toString());
		assertThatThrownBy(() -> validator.postProcessEnvironment(environment("", variables), null))
				.hasMessageContaining(property);
	}

	private LinkedHashMap<String, Object> containerVariables(String profile) {
		var variables = productionVariables();
		variables.put("GTOG_REQUIRE_EXTERNAL_CONFIG", "true");
		if (!profile.isEmpty()) { variables.put("SPRING_PROFILES_ACTIVE", profile); }
		return variables;
	}

	private Path externalFile(String database, String additionalProperties) throws IOException {
		return Files.writeString(tempDir.resolve("application.properties"), """
				spring.mongodb.database=%s
				spring.mongodb.uri=${MONGODB_URI:}
				app.public-base-url=${PUBLIC_BASE_URL:}
				app.cors.allowed-origin=${APP_CORS_ALLOWED_ORIGIN:}
				app.mail.from=${MAIL_FROM:}
				spring.mail.username=${MAILJET_API_KEY:}
				spring.mail.password=${MAILJET_SECRET_KEY:}
				""".formatted(database) + additionalProperties);
	}

	private StandardEnvironment environment(String profiles, Map<String, Object> variables) {
		if (profiles.equals("prod")) {
			variables.putIfAbsent("SPRING_CONFIG_ADDITIONAL_LOCATION",
					Path.of("src/test/resources/deployment/application-prod.properties").toAbsolutePath().toUri().toString());
		}
		var environment = new StandardEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
		if (!profiles.isEmpty()) { environment.setActiveProfiles(profiles.split(",")); }
		ConfigDataEnvironmentPostProcessor.applyTo(environment);
		return environment;
	}

	private LinkedHashMap<String, Object> productionVariables() {
		return new LinkedHashMap<>(Map.of("MONGODB_URI", URI, "MAIL_FROM", "contact@example.invalid",
				"MAILJET_API_KEY", "fixture-key", "MAILJET_SECRET_KEY", "fixture-secret",
				"PUBLIC_BASE_URL", "https://gtog.example.invalid", "APP_CORS_ALLOWED_ORIGIN", "https://gtog.example.invalid"));
	}
}

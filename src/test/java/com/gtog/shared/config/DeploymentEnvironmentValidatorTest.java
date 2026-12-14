package com.gtog.shared.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeploymentEnvironmentValidatorTest {
	private static final String URI = "mongodb://fixture:synthetic-secret@127.0.0.1/?authSource=gtog_dev";
	private final DeploymentEnvironmentValidator validator = new DeploymentEnvironmentValidator();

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

	private StandardEnvironment environment(String profiles, Map<String, Object> variables) {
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

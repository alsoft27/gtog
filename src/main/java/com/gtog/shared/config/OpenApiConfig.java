package com.gtog.shared.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.PathItem.HttpMethod;
import org.springdoc.core.customizers.OpenApiCustomizer;

import java.util.List;
import io.swagger.v3.oas.models.info.Info;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

	@Bean
	public OpenAPI gtogOpenApi() {
		return new OpenAPI()
				.components(new Components()
						.addSecuritySchemes("session", apiKey(SecurityScheme.In.COOKIE, "JSESSIONID"))
						.addSecuritySchemes("csrfCookie", apiKey(SecurityScheme.In.COOKIE, "XSRF-TOKEN"))
						.addSecuritySchemes("csrfHeader", apiKey(SecurityScheme.In.HEADER, "X-XSRF-TOKEN")))
				.info(new Info()
						.title("gtog API")
						.version("v1")
						.description("API del backend de gtog, la aplicacion de organizacion de eventos. "
								+ "El anfitrion crea el evento y gestiona invitados; cada invitado responde "
								+ "desde su enlace único o desde sus participaciones con sesión."));
	}

	@Bean
	OpenApiCustomizer protectedWriteSecurity() {
		return api -> {
			if (api.getPaths() == null) { return; }
			// Springdoc publica un único esquema a partir de la anotación. Estas escrituras exigen los tres juntos.
			requireSessionAndCsrf(api, "/api/events/{id}", HttpMethod.DELETE);
			requireSessionAndCsrf(api, "/api/participations/{eventId}/response", HttpMethod.PUT);
			requireSessionAndCsrf(api, "/api/participations/{eventId}/comments", HttpMethod.POST);
			requireSessionAndCsrf(api, "/api/participations/{eventId}/comments/{commentId}", HttpMethod.DELETE);
		};
	}

	private void requireSessionAndCsrf(OpenAPI api, String path, HttpMethod method) {
		var item = api.getPaths().get(path);
		if (item == null) { return; }
		var operation = item.readOperationsMap().get(method);
		if (operation != null) {
			operation.setSecurity(List.of(new SecurityRequirement().addList("session").addList("csrfCookie").addList("csrfHeader")));
		}
	}

	private SecurityScheme apiKey(SecurityScheme.In in, String name) {
		return new SecurityScheme().type(SecurityScheme.Type.APIKEY).in(in).name(name);
	}

}

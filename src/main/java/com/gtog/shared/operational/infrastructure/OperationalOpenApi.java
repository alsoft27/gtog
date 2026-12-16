package com.gtog.shared.operational.infrastructure;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.gtog.shared.operational.Operation;

import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;

@Configuration(proxyBeanMethods = false)
class OperationalOpenApi {
	private static final String LIMIT = "Límite operativo temporal (OPERATION_RATE_LIMITED).";
	private static final String WALL_LIMIT = "Límite existente de frecuencia del muro (COMMENT_RATE_LIMIT). ";
	private static final String DISABLED = "Operación deshabilitada o pendiente de configuración (OPERATION_DISABLED).";
	private static final String PREFIX = "#/components/responses/";

	@Bean
	OperationCustomizer operationalResponses() {
		return (api, handler) -> {
			var control = handler.getMethodAnnotation(OperationalControl.class);
			if (control == null) { return api; }
			String rate = control.value() == Operation.COMMENT_PUBLICATION
					? "OperationalWallRateLimited" : "OperationalRateLimited";
			api.getResponses().addApiResponse("429", new ApiResponse().$ref(PREFIX + rate))
					.addApiResponse("503", new ApiResponse().$ref(PREFIX + "OperationalDisabled"));
			return api;
		};
	}

	@Bean
	OpenApiCustomizer operationalResponseComponents() {
		return api -> api.getComponents()
				.addResponses("OperationalRateLimited", rateLimit(LIMIT))
				.addResponses("OperationalWallRateLimited", rateLimit(WALL_LIMIT + LIMIT))
				.addResponses("OperationalDisabled", response(DISABLED));
	}

	private static ApiResponse rateLimit(String description) {
		return response(description).addHeaderObject("Retry-After",
				new Header().description("Segundos hasta el próximo intento cuando se conoce el plazo.")
						.schema(new IntegerSchema().minimum(java.math.BigDecimal.ONE)));
	}

	private static ApiResponse response(String description) {
		return new ApiResponse().description(description)
				.addHeaderObject("Cache-Control", new Header().description("Valor exacto.")
						.schema(new StringSchema()._const("no-store")))
				.content(new Content().addMediaType("application/problem+json",
						new MediaType().schema(new Schema<>().$ref("#/components/schemas/ProblemDetail"))));
	}
}

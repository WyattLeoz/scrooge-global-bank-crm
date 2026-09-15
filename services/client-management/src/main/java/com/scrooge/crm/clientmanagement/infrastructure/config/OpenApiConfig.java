package com.scrooge.crm.clientmanagement.infrastructure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.math.BigDecimal;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH = "bearerAuth";
    public static final String CORRELATION_ID = "CorrelationId";
    public static final String IDEMPOTENCY_KEY = "IdempotencyKey";
    public static final String PROBLEM = "Problem";
    public static final String PAGE_METADATA = "PageMetadata";

    @Bean
    OpenAPI clientManagementOpenApi() {
        return new OpenAPI()
            .openapi("3.1.0")
            .info(new Info()
                .title("Scrooge CRM Client Management API")
                .version("v1")
                .description("Internal APIs for client-management profiles and service coordination."))
            .components(new Components()
                .addSecuritySchemes(BEARER_AUTH, bearerScheme())
                .addParameters(CORRELATION_ID, correlationIdParameter())
                .addParameters(IDEMPOTENCY_KEY, idempotencyKeyParameter())
                .addSchemas(PROBLEM, problemSchema())
                .addSchemas(PAGE_METADATA, pageMetadataSchema()));
    }

    @Bean
    GroupedOpenApi publicApi() {
        return GroupedOpenApi.builder()
            .group("public")
            .displayName("Agent client-management API")
            .pathsToMatch("/api/**")
            .build();
    }

    @Bean
    GroupedOpenApi internalApi() {
        return GroupedOpenApi.builder()
            .group("internal")
            .displayName("Service-to-service client-management API")
            .pathsToMatch("/internal/**")
            .build();
    }

    private SecurityScheme bearerScheme() {
        return new SecurityScheme()
            .name("Authorization")
            .type(SecurityScheme.Type.HTTP)
            .scheme("bearer")
            .bearerFormat("JWT")
            .description("Amazon Cognito OAuth 2.0 access token. ID tokens are rejected.");
    }

    private Parameter correlationIdParameter() {
        return new Parameter()
            .name("X-Correlation-ID")
            .in("header")
            .required(false)
            .description("Caller-supplied safe correlation ID; the service generates one when omitted.")
            .schema(new StringSchema().maxLength(64).example("req-01J7EXAMPLE"));
    }

    private Parameter idempotencyKeyParameter() {
        return new Parameter()
            .name("Idempotency-Key")
            .in("header")
            .required(false)
            .description("Stable caller key for operations that explicitly support idempotent retries.")
            .schema(new StringSchema().maxLength(128).example("01J7EXAMPLE8V7A2X4K9Q"));
    }

    private Schema<?> problemSchema() {
        return new ObjectSchema()
            .description("RFC 9457 problem details with stable service extensions.")
            .addProperty("type", new StringSchema().format("uri").example("https://api.scrooge.example/problems/validation-error"))
            .addProperty("title", new StringSchema().example("Bad Request"))
            .addProperty("status", new IntegerSchema().format("int32").example(400))
            .addProperty("detail", new StringSchema().example("Request validation failed"))
            .addProperty("instance", new StringSchema().format("uri-reference").example("/api/v1/clients"))
            .addProperty("code", new StringSchema().example("validation-error"))
            .addProperty("correlationId", new StringSchema().example("req-01J7EXAMPLE"))
            .addProperty("errors", new ArraySchema().items(new ObjectSchema()
                .addProperty("field", new StringSchema().example("firstName"))
                .addProperty("message", new StringSchema().example("must contain 2 to 50 characters"))));
    }

    private Schema<?> pageMetadataSchema() {
        return new ObjectSchema()
            .description("Stable zero-based pagination metadata.")
            .addProperty("page", new IntegerSchema().minimum(BigDecimal.ZERO).example(0))
            .addProperty("size", new IntegerSchema().minimum(BigDecimal.ONE).example(20))
            .addProperty("totalElements", new IntegerSchema().format("int64").minimum(BigDecimal.ZERO).example(37))
            .addProperty("totalPages", new IntegerSchema().minimum(BigDecimal.ZERO).example(2))
            .addProperty("hasNext", new io.swagger.v3.oas.models.media.BooleanSchema().example(true))
            .addProperty("hasPrevious", new io.swagger.v3.oas.models.media.BooleanSchema().example(false));
    }
}

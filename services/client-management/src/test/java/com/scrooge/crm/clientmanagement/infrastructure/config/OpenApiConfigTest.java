package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenApiConfigTest {

    private final OpenApiConfig config = new OpenApiConfig();

    @Test
    void contractFoundationUsesOpenApi31BearerAuthAndSharedSchemas() {
        var openApi = config.clientManagementOpenApi();

        assertThat(openApi.getOpenapi()).isEqualTo("3.1.1");
        assertThat(openApi.getInfo().getTitle()).isEqualTo("Scrooge CRM Client Management API");
        assertThat(openApi.getComponents().getSecuritySchemes()).containsKey(OpenApiConfig.BEARER_AUTH);
        assertThat(openApi.getComponents().getSecuritySchemes().get(OpenApiConfig.BEARER_AUTH).getScheme())
            .isEqualTo("bearer");
        assertThat(openApi.getComponents().getParameters())
            .containsKeys(OpenApiConfig.CORRELATION_ID, OpenApiConfig.IDEMPOTENCY_KEY);
        assertThat(openApi.getComponents().getSchemas())
            .containsKeys(OpenApiConfig.PROBLEM, OpenApiConfig.PAGE_METADATA);
    }

    @Test
    void publicAndInternalContractsHaveIndependentPathGroups() {
        assertThat(config.publicApi().getGroup()).isEqualTo("public");
        assertThat(config.publicApi().getPathsToMatch()).containsExactly("/api/**");
        assertThat(config.internalApi().getGroup()).isEqualTo("internal");
        assertThat(config.internalApi().getPathsToMatch()).containsExactly("/internal/**");
    }
}

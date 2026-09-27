package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class OpenApiExposureConfigTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    @Test
    void documentationIsDisabledByDefaultAndExplicitlyInProduction() throws IOException {
        assertThat(property("application.yml", "springdoc.api-docs.enabled")).isEqualTo(false);
        assertThat(property("application.yml", "springdoc.swagger-ui.enabled")).isEqualTo(false);
        assertThat(property("application-prod.yml", "springdoc.api-docs.enabled")).isEqualTo(false);
        assertThat(property("application-prod.yml", "springdoc.swagger-ui.enabled")).isEqualTo(false);
    }

    @Test
    void documentationIsEnabledForLocalAndTestProfiles() throws IOException {
        assertThat(property("application-local.yml", "springdoc.api-docs.enabled")).isEqualTo(true);
        assertThat(property("application-local.yml", "springdoc.swagger-ui.enabled")).isEqualTo(true);
        assertThat(property("application-test.yml", "springdoc.api-docs.enabled")).isEqualTo(true);
        assertThat(property("application-test.yml", "springdoc.swagger-ui.enabled")).isEqualTo(true);
    }

    private Object property(String resource, String name) throws IOException {
        return loader.load(resource, new ClassPathResource(resource)).getFirst().getProperty(name);
    }
}

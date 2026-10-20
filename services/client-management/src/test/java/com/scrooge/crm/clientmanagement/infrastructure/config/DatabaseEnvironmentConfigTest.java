package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class DatabaseEnvironmentConfigTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    @Test
    void localDatasourceRequiresEnvironmentValues() throws IOException {
        assertThat(property("spring.datasource.url")).isEqualTo("${DB_URL}");
        assertThat(property("spring.datasource.username")).isEqualTo("${DB_USERNAME}");
        assertThat(property("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
    }

    @Test
    void productionDatasourceUsesCanonicalSpringEnvironmentValues() throws IOException {
        assertThat(property("application-prod.yml", "spring.datasource.url"))
            .isEqualTo("${SPRING_DATASOURCE_URL}");
    }

    @Test
    void productionUsesSeparateMigrationsWithoutStandaloneAccountCredentials() throws IOException {
        assertThat(property("application-prod.yml", "spring.flyway.enabled")).isEqualTo(false);
        assertThat(property("application-prod.yml", "spring.security.oauth2.client.registration.account-management.client-id"))
            .isNull();
        assertThat(property("application-prod.yml", "spring.security.oauth2.client.registration.user-management.client-id"))
            .isEqualTo("${CRM_USER_MANAGEMENT_CLIENT_ID}");
    }

    @Test
    void composeRequiresTheSameEnvironmentCredentials() throws IOException {
        String compose = Files.readString(Path.of("compose.yml"));

        assertThat(compose)
            .contains("POSTGRES_DB: ${DB_NAME}")
            .contains("POSTGRES_USER: ${DB_USERNAME}")
            .contains("POSTGRES_PASSWORD: ${DB_PASSWORD}")
            .contains("${DB_HOST_PORT:-5432}:5432");
    }

    @Test
    void mutableRuntimeSettingsCanBeOverriddenByEnvironment() throws IOException {
        assertThat(property("application.yml", "server.port")).isEqualTo("${SERVER_PORT:8080}");
        assertThat(property("application.yml", "spring.lifecycle.timeout-per-shutdown-phase"))
            .isEqualTo("${SERVER_SHUTDOWN_TIMEOUT:20s}");
        assertThat(property("application.yml", "spring.datasource.hikari.connection-timeout"))
            .isEqualTo("${DB_CONNECTION_TIMEOUT_MS:3000}");
        assertThat(property("application.yml", "crm.region.country"))
            .isEqualTo("${CRM_REGION_COUNTRY:Singapore}");
        assertThat(property("application.yml", "crm.region.state"))
            .isEqualTo("${CRM_REGION_STATE:Singapore}");
        assertThat(property("application.yml", "crm.region.calendar-zone"))
            .isEqualTo("${CRM_REGION_CALENDAR_ZONE:Asia/Singapore}");
    }

    @Test
    void exampleEnvironmentDocumentsEveryRuntimeOverride() throws IOException {
        String example = Files.readString(Path.of(".env.example"));

        assertThat(example)
            .contains("DB_HOST_PORT=", "DB_POOL_MIN_IDLE=", "DB_POOL_MAX_SIZE=")
            .contains("DB_CONNECTION_TIMEOUT_MS=", "SERVER_PORT=", "SERVER_SHUTDOWN_TIMEOUT=")
            .contains("CRM_REGION_COUNTRY=", "CRM_REGION_STATE=", "CRM_REGION_CALENDAR_ZONE=");
    }

    private Object property(String name) throws IOException {
        return property("application-local.yml", name);
    }

    private Object property(String resource, String name) throws IOException {
        return loader.load(
            resource,
            new ClassPathResource(resource)
        ).getFirst().getProperty(name);
    }
}

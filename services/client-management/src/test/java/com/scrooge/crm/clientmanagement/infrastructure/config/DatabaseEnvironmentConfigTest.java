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
    void composeRequiresTheSameEnvironmentCredentials() throws IOException {
        String compose = Files.readString(Path.of("compose.yml"));

        assertThat(compose)
            .contains("POSTGRES_DB: ${DB_NAME}")
            .contains("POSTGRES_USER: ${DB_USERNAME}")
            .contains("POSTGRES_PASSWORD: ${DB_PASSWORD}");
    }

    private Object property(String name) throws IOException {
        return loader.load(
            "application-local.yml",
            new ClassPathResource("application-local.yml")
        ).getFirst().getProperty(name);
    }
}

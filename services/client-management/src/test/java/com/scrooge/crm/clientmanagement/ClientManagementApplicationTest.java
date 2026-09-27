package com.scrooge.crm.clientmanagement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

class ClientManagementApplicationTest {

    @Test
    void applicationDeclaresBootAndConfigurationPropertyScanning() {
        assertThat(ClientManagementApplication.class).hasAnnotation(SpringBootApplication.class);
        assertThat(ClientManagementApplication.class).hasAnnotation(ConfigurationPropertiesScan.class);
    }
}


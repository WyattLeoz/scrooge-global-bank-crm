package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class HealthProbesIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private final MockMvcTester mvc;

    @Autowired
    HealthProbesIT(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @Test
    void livenessAndReadinessProbes_return200UpWithZeroDetailLeakage() throws Exception {
        var livenessResult = mvc.get().uri("/actuator/health/liveness").exchange();
        assertThat(livenessResult).hasStatusOk();
        assertThat(livenessResult).bodyJson().extractingPath("$.status").asString().isEqualTo("UP");
        assertThat(livenessResult).bodyJson().extractingPath("$.components").isNull();
        assertThat(livenessResult).bodyJson().extractingPath("$.details").isNull();

        var readinessResult = mvc.get().uri("/actuator/health/readiness").exchange();
        assertThat(readinessResult).hasStatusOk();
        assertThat(readinessResult).bodyJson().extractingPath("$.status").asString().isEqualTo("UP");
        assertThat(readinessResult).bodyJson().extractingPath("$.components").isNull();
        assertThat(readinessResult).bodyJson().extractingPath("$.details").isNull();
    }
}

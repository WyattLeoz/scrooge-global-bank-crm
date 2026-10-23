package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The service starts against a real PostgreSQL, Flyway runs, and the probes answer. Business
 * routes stay closed: until the API is secured with tokens, nothing but health is reachable.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicationStartsIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Value("${local.server.port}")
    private int port;

    @Test
    void readinessAndLivenessAreUp() {
        RestClient client = RestClient.create("http://localhost:" + port);

        assertThat(client.get().uri("/actuator/health/readiness").retrieve().toBodilessEntity()
                .getStatusCode().value()).isEqualTo(200);
        assertThat(client.get().uri("/actuator/health/liveness").retrieve().toBodilessEntity()
                .getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void everythingElseIsDenied() {
        RestClient client = RestClient.create("http://localhost:" + port);

        int status = client.get().uri("/api/v1/outreach/queue")
                .exchange((request, response) -> response.getStatusCode().value());

        assertThat(status).isIn(401, 403);
    }
}

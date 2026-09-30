package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves the application context starts against a real PostgreSQL container.
 *
 * <p>No domain tables exist yet, so Flyway has nothing to migrate — this is
 * purely a wiring check for the Phase 1 skeleton. Phase 2 adds schema-bearing
 * coverage once entities and migrations exist.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class MeetingCopilotApplicationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void applicationContextStartsAgainstRealPostgres(ApplicationContext context) {
        assertThat(context).isNotNull();
    }
}

package com.scrooge.crm.engagementoutreach.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.Postgres17;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Aurora uses a service-owned schema, unlike the public-schema local default. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.flyway.default-schema=engagement_outreach",
        "spring.flyway.schemas=engagement_outreach",
        "spring.jpa.properties.hibernate.default_schema=engagement_outreach"
})
class AuroraSchemaIT {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Autowired JdbcTemplate jdbc;

    @Test void hibernateValidatesAgainstTheIsolatedSchema() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM engagement_outreach.flyway_schema_history WHERE success", Integer.class))
                .isGreaterThanOrEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM engagement_outreach.snapshot_sync_run", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.snapshot_sync_run') IS NULL", Boolean.class)).isTrue();
    }
}

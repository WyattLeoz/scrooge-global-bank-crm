package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.MAYA;
import static com.scrooge.crm.engagementoutreach.support.TestJwt.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.support.TestJwt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Spec §21.2 A06: an agent may log only so many attempts a minute. The limit is lowered to 2 here. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "crm.outreach.demo.seed-on-startup=true",
        "crm.outreach.logging.rate-limit-per-minute=2"})
@AutoConfigureMockMvc
@Import(TestJwt.Config.class)
class AttemptRateLimitIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @Autowired
    private MockMvcTester mvc;

    private MvcTestResult branchVisit(int story) {
        return mvc.post().uri("/api/v1/outreach/clients/{id}/attempts",
                        UUID.fromString("5e1e0000-0000-4000-8000-%012d".formatted(story)))
                .header("Authorization", bearer(MAYA))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"direction\":\"INBOUND\",\"channel\":\"BRANCH\",\"purpose\":\"SERVICE\",\"outcome\":\"CONNECTED\"}")
                .exchange();
    }

    @Test
    void theThirdLogInAMinuteIsRefused() {
        assertThat(branchVisit(1)).hasStatus(201);
        assertThat(branchVisit(3)).hasStatus(201);

        MvcTestResult third = branchVisit(9);

        assertThat(third).hasStatus(429).hasHeader("Retry-After", "60");
        assertThat(third).bodyJson().extractingPath("$.code").isEqualTo("rate-limited");
    }
}

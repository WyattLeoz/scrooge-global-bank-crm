package com.scrooge.crm.engagementoutreach.integration;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.*;

import static org.assertj.core.api.Assertions.*;

import com.scrooge.crm.engagementoutreach.domain.workflow.*;
import com.scrooge.crm.engagementoutreach.support.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Optional visual acceptance: real workflow HTTP/PostgreSQL; synthetic identity, clients and model.
 */
@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "crm.outreach.mode=demo",
            "crm.outreach.scheduling.enabled=false",
            "crm.outreach.demo.seed-on-startup=false", "crm.outreach.workflow.model=fake",
            "crm.outreach.workflow.demo-clock=true", "crm.outreach.workflow.worker-enabled=false",
            "logging.level.org.springframework=INFO"
        })
@Import(TestJwt.Config.class)
@org.junit.jupiter.api.condition.EnabledIfSystemProperty(
        named = "outreach.workflow.evidence",
        matches = "true")
class WorkflowEvidenceIT {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void realLocalBrowserScreenshots() throws Exception {
        var clients = WorkflowDemoData.seed(jdbc);
        var service = java.nio.file.Path.of("").toAbsolutePath();
        if (!java.nio.file.Files.isDirectory(service.resolve("src")))
            service = service.resolve("services/engagement-outreach");
        var output = service.resolve("target/workflow-evidence");
        java.nio.file.Files.createDirectories(output);
        var process =
                new ProcessBuilder(
                                "npx",
                                "playwright",
                                "test",
                                "e2e/workflow-evidence.spec.ts",
                                "--project=desktop",
                                "--workers=1")
                        .directory(service.resolve("../../frontend").normalize().toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(output.resolve("browser.log").toFile());
        process.environment().put("WORKFLOW_EVIDENCE_URL", "http://127.0.0.1:" + port);
        process.environment().put("WORKFLOW_EVIDENCE_TOKEN", bearer(MAYA));
        process.environment().put("WORKFLOW_EVIDENCE_CAMPAIGN", clients.campaign().toString());
        process.environment().put("WORKFLOW_EVIDENCE_ADA", clients.ada().toString());
        process.environment().put("WORKFLOW_EVIDENCE_OUTPUT", output.toString());
        var browser = process.start();
        try {
            assertThat(browser.waitFor(180, TimeUnit.SECONDS))
                    .as("Browser completion; see target/workflow-evidence/browser.log")
                    .isTrue();
            assertThat(browser.exitValue())
                    .as("Browser assertions; see target/workflow-evidence/browser.log")
                    .isZero();
        } finally {
            if (browser.isAlive()) browser.destroyForcibly();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outreach_workflow_run", Integer.class))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outreach_workflow_dispatch", Integer.class))
                .isEqualTo(3);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM contact_attempt WHERE direction='INBOUND' AND"
                                        + " channel='EMAIL'",
                                Integer.class))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM outreach_workflow_run WHERE"
                                        + " payload->>'taskStatus'='OPEN'",
                                Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM scheduled_callback", Integer.class))
                .isZero();
    }
}

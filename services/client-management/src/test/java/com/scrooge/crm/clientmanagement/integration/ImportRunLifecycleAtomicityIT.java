package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRun;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunLifecycleService;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ImportRunLifecycleAtomicityIT {
    private static final Instant STARTED = Instant.parse("2026-10-11T00:00:00Z");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    @MockitoBean
    private ImportAuditRecorder audits;

    @Autowired
    private ImportRunLifecycleService lifecycle;

    @Autowired
    private ImportRunRepository runs;

    @Test
    void startRollsBackWhenItsAuditCannotBePersisted() {
        long before = runs.count();
        doThrow(new IllegalStateException("audit unavailable")).when(audits)
            .recordRunStarted(any(), any(), any(), any());

        assertThatThrownBy(() -> lifecycle.start("CORE-BANK", "SG-TEST-ENTITY", null, STARTED))
            .isInstanceOf(IllegalStateException.class);

        assertThat(runs.count()).isEqualTo(before);
    }

    @Test
    void completionRollsBackWhenItsAuditCannotBePersisted() {
        ImportRun run = runs.saveAndFlush(new ImportRun("CORE-BANK", "SG-TEST-ENTITY", null, STARTED));
        doThrow(new IllegalStateException("audit unavailable")).when(audits)
            .recordRunOutcome(any(), any(), any(), any(), any());
        var evidence = new ImportRunLifecycleService.CompletionEvidence(STARTED, STARTED.plusSeconds(5),
            1, 1, 0, Set.of());

        assertThatThrownBy(() -> lifecycle.complete(run.runId(), ImportRunStatus.SUCCEEDED, null, evidence))
            .isInstanceOf(IllegalStateException.class);

        assertThat(runs.findById(run.runId()).orElseThrow().status()).isEqualTo(ImportRunStatus.RUNNING);
    }
}

package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.ImportAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointStore;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCursorResetException;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCursorResetService;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.shared.SanitizedJson;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A cursor reset/rewind requires an authenticated actor and a reason and is audited. Reprocessing
 * after a reset remains safe because the source identity key is unique.
 */
class ImportCursorResetServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-11T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    private final ImportCheckpointStore checkpointStore = mock(ImportCheckpointStore.class);
    private final ImportAuditRecorder auditRecorder = mock(ImportAuditRecorder.class);
    private final SanitizedJson json = mock(SanitizedJson.class);
    private final ImportCursorResetService service = new ImportCursorResetService(
        checkpointStore, auditRecorder, new LegalEntityContext(ENTITY), Clock.fixed(NOW, ZoneOffset.UTC), json);

    {
        when(json.write(any())).thenReturn("{\"reason\":\"sanitized\"}");
    }

    @Test
    void rewindSetsTheCursorAndAuditsTheReason() {
        ImportCheckpoint checkpoint = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        checkpoint.advance("cursor-committed", UUID.randomUUID(), NOW);
        when(checkpointStore.acquire(SOURCE, ENTITY)).thenReturn(checkpoint);

        ImportCheckpoint reset = service.resetCursor(SOURCE, "cursor-earlier", "operator-1",
            "reset-op-1", "corr-1", "operator rewind for investigation");

        assertThat(reset.committedCursor()).isEqualTo("cursor-earlier");
        verify(auditRecorder).recordCursorReset(eq("reset-op-1"), eq("corr-1"), eq("operator-1"),
            eq(ImportAuditOutcome.SUCCEEDED), eq("OPERATOR_REQUEST"), any());
    }

    @Test
    void rewindToTheBeginningDoesNotRequireATargetCursor() {
        ImportCheckpoint checkpoint = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        checkpoint.advance("cursor-committed", UUID.randomUUID(), NOW);
        when(checkpointStore.acquire(SOURCE, ENTITY)).thenReturn(checkpoint);

        ImportCheckpoint reset = service.resetCursor(SOURCE, null, "operator-1",
            "reset-op-1", "corr-1", "full rewind");

        assertThat(reset.committedCursor()).isNull();
    }

    @Test
    void refusesWithoutAnAuthenticatedActor() {
        assertThatThrownBy(() -> service.resetCursor(SOURCE, "cursor-earlier", " ",
            "reset-op-1", "corr-1", "reason"))
            .isInstanceOf(ImportCursorResetException.class);
        verify(checkpointStore, never()).acquire(any(), any());
        verify(auditRecorder, never()).recordCursorReset(any(), any(), any(), any(), any(), any());
    }

    @Test
    void refusesWithoutAReason() {
        assertThatThrownBy(() -> service.resetCursor(SOURCE, "cursor-earlier", "operator-1",
            "reset-op-1", "corr-1", "  "))
            .isInstanceOf(ImportCursorResetException.class);
        verify(checkpointStore, never()).acquire(any(), any());
        verify(auditRecorder, never()).recordCursorReset(any(), any(), any(), any(), any(), any());
    }
}

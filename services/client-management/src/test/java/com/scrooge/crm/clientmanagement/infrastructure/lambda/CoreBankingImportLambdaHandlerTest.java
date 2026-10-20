package com.scrooge.crm.clientmanagement.infrastructure.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.amazonaws.services.lambda.runtime.Context;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunStatus;
import com.scrooge.crm.clientmanagement.domain.importing.ImportRunSummary;
import com.scrooge.crm.clientmanagement.infrastructure.corebanking.CoreBankingImportService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Proves the Lambda entry point is a thin, single-invocation adapter: it calls
 * {@link CoreBankingImportService#importChanges()} exactly once and returns only a sanitized summary
 * that never carries a transaction payload, amount, token, secret, or the opaque source cursor. A
 * terminal {@code FAILED} status is surfaced as an invocation error so the Scheduler retry policy and
 * dead-letter queue can observe it.
 */
class CoreBankingImportLambdaHandlerTest {

    private static final String LEGAL_ENTITY = "SG-TEST-ENTITY";

    private final CoreBankingImportService importService = mock(CoreBankingImportService.class);
    private final CoreBankingImportLambdaHandler handler =
        new CoreBankingImportLambdaHandler(importService, LEGAL_ENTITY);
    private final Context context = mock(Context.class);

    @Test
    void invokesTheImporterExactlyOnce() {
        when(importService.importChanges()).thenReturn(
            new ImportRunSummary(UUID.randomUUID(), ImportRunStatus.SUCCEEDED, 10, 9, 1, "opaque-cursor"));

        handler.handleRequest(Map.of(), context);

        verify(importService, times(1)).importChanges();
        verifyNoMoreInteractions(importService);
    }

    @Test
    void returnsOnlyASanitizedSummary() {
        UUID runId = UUID.randomUUID();
        when(importService.importChanges()).thenReturn(
            new ImportRunSummary(runId, ImportRunStatus.PARTIALLY_SUCCESSFUL, 12, 10, 2, "opaque-cursor"));

        Map<String, Object> result = handler.handleRequest(Map.of(), context);

        assertThat(result).containsOnlyKeys(
            "runId", "status", "processed", "accepted", "rejected", "legalEntityId");
        assertThat(result.get("runId")).isEqualTo(runId.toString());
        assertThat(result.get("status")).isEqualTo("PARTIALLY_SUCCESSFUL");
        assertThat(result.get("processed")).isEqualTo(12);
        assertThat(result.get("accepted")).isEqualTo(10);
        assertThat(result.get("rejected")).isEqualTo(2);
        assertThat(result.get("legalEntityId")).isEqualTo(LEGAL_ENTITY);
        // The committed opaque source cursor must never leave the process in the invocation result.
        assertThat(result.toString()).doesNotContain("opaque-cursor");
    }

    @Test
    void failedRunSignalsAnInvocationErrorWithoutLeakingSecrets() {
        UUID runId = UUID.randomUUID();
        when(importService.importChanges()).thenReturn(
            new ImportRunSummary(runId, ImportRunStatus.FAILED, 0, 0, 0, "opaque-cursor"));

        assertThatThrownBy(() -> handler.handleRequest(Map.of(), context))
            .isInstanceOf(ImportInvocationException.class)
            .hasMessageContaining(runId.toString())
            .satisfies(error -> assertThat(error.getMessage())
                .doesNotContain("opaque-cursor")
                .doesNotContainIgnoringCase("token")
                .doesNotContainIgnoringCase("secret")
                .doesNotContainIgnoringCase("password"));
    }

    @Test
    void rejectsAMissingLegalEntityAtConstruction() {
        assertThatThrownBy(() -> new CoreBankingImportLambdaHandler(importService, " "))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

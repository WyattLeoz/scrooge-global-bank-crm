package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AuditTrailTest {

    private static final Instant NOW = Instant.parse("2026-11-03T02:00:00Z");
    private final AuditOutboxRepository outbox = mock(AuditOutboxRepository.class);
    private final RequestCaseRepository cases = mock(RequestCaseRepository.class);
    private final AuditTrail audit = new AuditTrail(outbox, cases, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void ourOwnCodesBecomeReasonCodesTheAuditPipelineAccepts() {
        assertThat(AuditTrail.code("records-unavailable")).isEqualTo("RECORDS_UNAVAILABLE");
        assertThat(AuditTrail.code("model off")).isEqualTo("MODEL_OFF");
        assertThat(AuditTrail.code(null)).isNull();
        assertThat(AuditTrail.code("  ")).isNull();
        assertThat(AuditTrail.code("9x")).isNull();
    }

    @Test
    void anAgentsOwnActionNamesNoCaseAndNoClient() {
        audit.agentAction(AuditTrail.MAILBOX_CONNECTED, "agent-1");

        ArgumentCaptor<AuditOutbox> saved = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(outbox).save(saved.capture());
        assertThat(saved.getValue().action()).isEqualTo("CASE_MAILBOX_CONNECTED");
        assertThat(saved.getValue().caseId()).isNull();
        assertThat(saved.getValue().clientId()).isNull();
        assertThat(saved.getValue().actorId()).isEqualTo("agent-1");
        assertThat(saved.getValue().occurredAt()).isEqualTo(NOW);
    }

    @Test
    void anActionOnACaseKnownByIdIsRecordedWithTheCasesClient() {
        UUID caseId = UUID.randomUUID();
        RequestCase requestCase = mock(RequestCase.class);
        when(requestCase.clientRef()).thenReturn("client-7");
        when(cases.findById(caseId)).thenReturn(Optional.of(requestCase));

        audit.caseAction(AuditTrail.ATTACHMENT_DOWNLOADED, caseId, "agent-1", null, null);

        ArgumentCaptor<AuditOutbox> saved = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(outbox).save(saved.capture());
        assertThat(saved.getValue().caseId()).isEqualTo(caseId);
        assertThat(saved.getValue().clientId()).isEqualTo("client-7");
        assertThat(saved.getValue().idempotencyKey()).startsWith("case-action:");
    }
}

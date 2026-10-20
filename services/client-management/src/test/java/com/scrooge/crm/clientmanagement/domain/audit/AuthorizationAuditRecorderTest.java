package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuthorizationAuditRecorderTest {

    private static final Instant NOW = Instant.parse("2026-10-10T00:00:00Z");
    private final AuthorizationAuditOutboxPort outbox = mock(AuthorizationAuditOutboxPort.class);
    private final AuthorizationAuditRecorder recorder = new AuthorizationAuditRecorder(
        outbox,
        new LegalEntityContext("SG-TEST-ENTITY"),
        Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void recordsSanitizedDeniedIntent() {
        recorder.record("agent-id", "correlation-id", AuthorizationAuditOutcome.DENIED, "CLIENT_UNAVAILABLE");

        ArgumentCaptor<AuthorizationAuditEvent> captor = ArgumentCaptor.forClass(AuthorizationAuditEvent.class);
        verify(outbox).append(captor.capture());
        AuthorizationAuditEvent event = captor.getValue();
        assertThat(event.actorReference()).isEqualTo("agent-id");
        assertThat(event.correlationId()).isEqualTo("correlation-id");
        assertThat(event.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        assertThat(event.outcome()).isEqualTo(AuthorizationAuditOutcome.DENIED);
        assertThat(event.reason()).isEqualTo("CLIENT_UNAVAILABLE");
        assertThat(event.occurredAt()).isEqualTo(NOW);
    }

    @Test
    void auditPersistenceFailureFailsClosed() {
        doThrow(new IllegalStateException("database unavailable")).when(outbox).append(any());

        assertThatThrownBy(() -> recorder.record(
            "agent-id",
            "correlation-id",
            AuthorizationAuditOutcome.DENIED,
            "CLIENT_UNAVAILABLE"
        )).isInstanceOf(DependencyUnavailableException.class);
    }
}

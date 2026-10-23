package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.api.dto.EncryptedAuditPayloadRequest;
import com.scrooge.crm.usermanagement.api.dto.IngestAuditEventRequest;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

class AuditIngestionControllerTest {

    private final AuditIngestionService service = Mockito.mock(AuditIngestionService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AuditIngestionController controller = new AuditIngestionController(service, provider(meters));

    @Test
    void newEventReturnsCreatedAndIdenticalReplayReturnsOk() {
        IngestAuditEventRequest request = request();
        when(service.ingest(eq(CallingService.ACCOUNT_SERVICE), any())).thenReturn(AuditDeliveryOutcome.ACCEPTED);
        assertThat(controller.ingest(CallingService.ACCOUNT_SERVICE, request).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(service.ingest(eq(CallingService.ACCOUNT_SERVICE), any()))
                .thenReturn(AuditDeliveryOutcome.ALREADY_PRESENT);
        var replay = controller.ingest(CallingService.ACCOUNT_SERVICE, request);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody().status()).isEqualTo("ALREADY_PRESENT");

        assertThat(count("ACCOUNT_SERVICE", "ACCEPTED")).isEqualTo(1);
        assertThat(count("ACCOUNT_SERVICE", "ALREADY_PRESENT")).isEqualTo(1);
    }

    @Test
    void conflictUnavailableAndForbiddenPropagateToTheirHandlersAndAreCounted() {
        when(service.ingest(eq(CallingService.CLIENT_SERVICE), any()))
                .thenThrow(new ProblemException(Problem.AUDIT_EVENT_CONFLICT, UUID.randomUUID()))
                .thenThrow(new ProblemException(Problem.AUDIT_INGESTION_UNAVAILABLE))
                .thenThrow(new ProblemException(Problem.FORBIDDEN));

        assertThatThrownBy(() -> controller.ingest(CallingService.CLIENT_SERVICE, request()))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.AUDIT_EVENT_CONFLICT);
        assertThatThrownBy(() -> controller.ingest(CallingService.CLIENT_SERVICE, request()))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.AUDIT_INGESTION_UNAVAILABLE);
        assertThatThrownBy(() -> controller.ingest(CallingService.CLIENT_SERVICE, request()))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);

        assertThat(count("CLIENT_SERVICE", "CONFLICTED")).isEqualTo(1);
        assertThat(count("CLIENT_SERVICE", "UNAVAILABLE")).isEqualTo(1);
        assertThat(count("CLIENT_SERVICE", "FORBIDDEN")).isEqualTo(1);
    }

    @Test
    void malformedCiphertextIsRejectedBeforeReachingTheStoreAndCounted() {
        IngestAuditEventRequest malformed = new IngestAuditEventRequest(1, UUID.randomUUID(), "key", "SG", "corr",
                "actor", null, UUID.randomUUID(), null, null, "CLIENT_UPDATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), new EncryptedAuditPayloadRequest("kms-key", "not base64!"));

        assertThatThrownBy(() -> controller.ingest(CallingService.CLIENT_SERVICE, malformed))
                .isInstanceOf(IllegalArgumentException.class);

        Mockito.verifyNoInteractions(service);
        assertThat(count("CLIENT_SERVICE", "REJECTED")).isEqualTo(1);
    }

    private double count(String source, String outcome) {
        return meters.counter(AuditIngestionMetrics.METRIC_NAME, "source", source, "outcome", outcome).count();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MeterRegistry> provider(MeterRegistry registry) {
        ObjectProvider<MeterRegistry> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(registry);
        return provider;
    }

    private static IngestAuditEventRequest request() {
        return new IngestAuditEventRequest(1, UUID.randomUUID(), "key", "SG", "corr", "actor", null,
                UUID.randomUUID(), UUID.randomUUID(), null, "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), null);
    }
}

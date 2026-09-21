package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;

import com.scrooge.crm.usermanagement.api.dto.IngestAuditEventRequest;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;

class AuditIngestionControllerTest {

    private final AuditIngestionService service = Mockito.mock(AuditIngestionService.class);
    private final AuditIngestionController controller = new AuditIngestionController(service);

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
    }

    private static IngestAuditEventRequest request() {
        return new IngestAuditEventRequest(1, UUID.randomUUID(), "key", "SG", "corr", "actor", null,
                UUID.randomUUID(), UUID.randomUUID(), "ACCOUNT_CREATED", AuditOutcome.SUCCEEDED, null,
                Instant.parse("2026-09-21T00:00:00Z"), null);
    }
}

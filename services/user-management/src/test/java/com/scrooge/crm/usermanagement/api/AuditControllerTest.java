package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageImpl;

class AuditControllerTest {
    private final AuditReadService service = Mockito.mock(AuditReadService.class);
    private final AuditController controller = new AuditController(service);

    @Test
    void listMapsTheSanitizedPageWithoutPayload() {
        Actor actor = actor();
        AuditReadRecord event = event();
        when(service.list(actor, 0, 20)).thenReturn(new PageImpl<>(java.util.List.of(event)));

        var response = controller.list(actor, 0, 20);

        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.eventId()).isEqualTo(event.eventId());
            assertThat(item.action()).isEqualTo("LOGIN_SUCCEEDED");
        });
        verify(service).list(actor, 0, 20);
    }

    private static AuditReadRecord event() { return new AuditReadRecord(UUID.randomUUID(),
            com.scrooge.crm.usermanagement.domain.audit.AuditSourceService.USER_MANAGEMENT,
            "test-legal-entity", "SYSTEM", null, null, null, AuditAction.LOGIN_SUCCEEDED.name(),
            AuditOutcome.SUCCEEDED, null, Instant.parse("2026-09-17T00:00:00Z"), "audit-read"); }
    private static Actor actor() { UUID id = UUID.randomUUID(); return new Actor(id, Role.ADMIN, new SessionIdentity("sub-" + id, "family-" + id, Instant.parse("2026-09-17T00:00:00Z"))); }
}

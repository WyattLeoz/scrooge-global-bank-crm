package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageImpl;

class AuditReadServiceTest {
    private final AuditReadPort audit = Mockito.mock(AuditReadPort.class);
    private final UserPermissionPolicy permissions = new UserPermissionPolicy();
    private final AuditReadService service = new AuditReadService(audit, permissions);

    @Test
    void adminsMayListAndAgentsAreDeniedBeforeTheAuditStoreIsRead() {
        Actor admin = actor(Role.ADMIN);
        when(audit.list(any())).thenReturn(new PageImpl<>(java.util.List.of()));
        service.list(admin, 0, 20);
        verify(audit).list(any());
        Mockito.clearInvocations(audit);

        assertThatThrownBy(() -> service.list(actor(Role.AGENT), 0, 20))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);
        verifyNoInteractions(audit);
    }

    private static Actor actor(Role role) {
        UUID id = UUID.randomUUID();
        return new Actor(id, role, new SessionIdentity("sub-" + id, "family-" + id, Instant.parse("2026-09-17T00:00:00Z")));
    }
}

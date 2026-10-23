package com.scrooge.crm.usermanagement.domain.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import com.scrooge.crm.usermanagement.infrastructure.config.SharedAuditOwnerProperties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageRequest;

class ClientAuditReadServiceTest {

    private final AuditReadPort port = Mockito.mock(AuditReadPort.class);
    private final ClientAuditReadService service = new ClientAuditReadService(
            port, new SharedAuditOwnerProperties("SG", 1024));

    @Test
    void clientCallerIsAlwaysFilteredByConfiguredLegalEntityAndClientId() {
        UUID clientId = UUID.randomUUID();
        service.list(CallingService.CLIENT_SERVICE, clientId, 2, 25);
        verify(port).listClient(clientId, "SG", PageRequest.of(2, 25));
    }

    @Test
    void otherMachineCallersCannotUseTheClientView() {
        assertThatThrownBy(() -> service.list(CallingService.ACCOUNT_SERVICE, UUID.randomUUID(), 0, 20))
                .isInstanceOf(ProblemException.class).hasFieldOrPropertyWithValue("problem", Problem.FORBIDDEN);
    }
}

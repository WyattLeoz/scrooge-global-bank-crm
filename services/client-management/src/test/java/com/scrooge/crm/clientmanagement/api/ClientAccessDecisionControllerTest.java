package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.api.dto.ClientAccessDecisionRequest;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClientAccessDecisionControllerTest {

    @Test
    void returnsTheZeroPiiDomainDecision() {
        UUID clientId = UUID.randomUUID();
        Instant checkedAt = Instant.parse("2026-09-20T10:00:00Z");
        var service = new ClientAccessDecisionService(null, null) {
            @Override
            public ClientAccessDecision decide(
                UUID requestedClientId,
                String requestingActorId,
                String legalEntityId,
                ClientAccessAction action
            ) {
                assertThat(requestedClientId).isEqualTo(clientId);
                assertThat(requestingActorId).isEqualTo("actor");
                assertThat(legalEntityId).isEqualTo("SG");
                return ClientAccessDecision.allowed(clientId, legalEntityId, action, checkedAt);
            }
        };
        var controller = new ClientAccessDecisionController(service);

        var response = controller.decide(
            new ClientAccessDecisionRequest(clientId, "actor", "SG", ClientAccessAction.READ_ACCOUNTS), null
        );

        assertThat(response.allowed()).isTrue();
        assertThat(response.action()).isEqualTo("READ_ACCOUNTS");
        assertThat(response.reason()).isNull();
        assertThat(response.checkedAt()).isEqualTo(checkedAt);
    }
}

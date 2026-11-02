package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.api.dto.ClientAccessDecisionRequest;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService;
import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

class ClientAccessDecisionControllerTest {

    private static final Instant CHECKED_AT = Instant.parse("2026-09-20T10:00:00Z");
    private final UUID clientId = UUID.randomUUID();

    @Test
    void returnsTheZeroPiiDomainDecision() {
        var response = controller().decide(
            new ClientAccessDecisionRequest(clientId, "actor", "SG", ClientAccessAction.READ_ACCOUNTS), null
        );

        assertThat(response.allowed()).isTrue();
        assertThat(response.action()).isEqualTo("READ_ACCOUNTS");
        assertThat(response.reason()).isNull();
        assertThat(response.checkedAt()).isEqualTo(CHECKED_AT);
    }

    @ParameterizedTest
    @EnumSource(value = ClientAccessAction.class, names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void outreachMachineMayAskForOutreachActionsInItsOwnEntity(ClientAccessAction action) {
        var response = controller().decide(new ClientAccessDecisionRequest(clientId, "actor", "SG", action), machine());

        assertThat(response.allowed()).isTrue();
        assertThat(response.action()).isEqualTo(action.name());
        assertThatThrownBy(() -> controller().decide(
            new ClientAccessDecisionRequest(clientId, "actor", "HK", action), machine()))
            .isInstanceOf(ClientForbiddenException.class);
    }

    @ParameterizedTest
    @EnumSource(value = ClientAccessAction.class, names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void otherCallersMayNotAskForOutreachActions(ClientAccessAction action) {
        Authentication other = UsernamePasswordAuthenticationToken.authenticated("account-caller", null, java.util.List.of());

        assertThatThrownBy(() -> controller().decide(new ClientAccessDecisionRequest(clientId, "actor", "SG", action), other))
            .isInstanceOf(ClientForbiddenException.class);
        assertThatThrownBy(() -> controller().decide(new ClientAccessDecisionRequest(clientId, "actor", "SG", action), null))
            .isInstanceOf(ClientForbiddenException.class);
    }

    @ParameterizedTest
    @EnumSource(value = ClientAccessAction.class, names = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"}, mode = EnumSource.Mode.EXCLUDE)
    void outreachMachineMayNotAskForAnyOtherAction(ClientAccessAction action) {
        assertThatThrownBy(() -> controller().decide(new ClientAccessDecisionRequest(clientId, "actor", "SG", action), machine()))
            .isInstanceOf(ClientForbiddenException.class);
    }

    private static Authentication machine() {
        return UsernamePasswordAuthenticationToken.authenticated(
            new OutreachMachineIdentity("outreach-machine", "SG"), null, java.util.List.of());
    }

    private ClientAccessDecisionController controller() {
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
                return ClientAccessDecision.allowed(clientId, legalEntityId, action, CHECKED_AT);
            }
        };
        return new ClientAccessDecisionController(service);
    }
}

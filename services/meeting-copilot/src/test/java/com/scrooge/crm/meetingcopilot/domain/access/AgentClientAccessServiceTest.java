package com.scrooge.crm.meetingcopilot.domain.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Allow and deny coverage for invariant 1, the only entry point in this
 * phase. Uses an inline {@link AgentClientAccessPort} lambda rather than an
 * infrastructure adapter, so this unit test does not depend on how the real
 * or stub adapter happens to be implemented.
 */
class AgentClientAccessServiceTest {

    @Test
    void authorizeGrantsAccessWhenTheAgentIsAssignedTheClient() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        AgentClientAccessService service = new AgentClientAccessService(
                (agent, client) -> agent.equals(agentId) && client.equals(clientId));

        ClientAccessGrant grant = service.authorize(agentId, clientId);

        assertThat(grant.agentId()).isEqualTo(agentId);
        assertThat(grant.clientId()).isEqualTo(clientId);
    }

    @Test
    void authorizeDeniesAccessWhenTheAgentIsNotAssignedTheClient() {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        AgentClientAccessService service = new AgentClientAccessService((agent, client) -> false);

        assertThatThrownBy(() -> service.authorize(agentId, clientId))
                .isInstanceOf(AccessDeniedException.class)
                .extracting(ex -> ((AccessDeniedException) ex).clientId())
                .isEqualTo(clientId);
    }
}

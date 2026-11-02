package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ClientAccessDecisionServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-20T10:00:00Z");
    private final UUID clientId = UUID.randomUUID();

    @Test
    void outreachRetainsOwnershipEntityAndDeletedClientChecks() {
        assertThat(service(Optional.of(mock(Client.class))).decide(clientId, "actor", "SG", ClientAccessAction.RECORD_OUTREACH).allowed()).isTrue();
        assertThat(service(Optional.empty()).decide(clientId, "actor", "SG", ClientAccessAction.RECORD_OUTREACH).allowed()).isFalse();
        assertThat(ClientAccessAction.RECORD_OUTREACH.isReadOnly()).isFalse();
    }

    @Test
    void readingOutreachHistoryIsDecidedLikeRecordingOutreach() {
        var allowed = service(Optional.of(mock(Client.class)))
            .decide(clientId, "actor", "SG", ClientAccessAction.READ_OUTREACH_HISTORY);
        var denied = service(Optional.empty())
            .decide(clientId, "actor", "SG", ClientAccessAction.READ_OUTREACH_HISTORY);

        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.reason()).isNull();
        assertThat(allowed.action()).isEqualTo(ClientAccessAction.READ_OUTREACH_HISTORY);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.reason()).isEqualTo("CLIENT_UNAVAILABLE");
        assertThat(ClientAccessAction.OUTREACH)
            .containsExactlyInAnyOrder(ClientAccessAction.RECORD_OUTREACH, ClientAccessAction.READ_OUTREACH_HISTORY);
    }

    @Test
    void allowsAnOwnedVisibleClientWithoutReturningProfileData() {
        var service = service(Optional.of(mock(Client.class)));

        ClientAccessDecision decision = service.decide(
            clientId,
            "actor",
            "SG",
            ClientAccessAction.READ_ACCOUNTS
        );

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.reason()).isNull();
        assertThat(decision.checkedAt()).isEqualTo(NOW);
    }

    @Test
    void returnsOneIndistinguishableDenialForMissingOwnershipEntityOrLifecycle() {
        var service = service(Optional.empty());

        ClientAccessDecision decision = service.decide(
            clientId,
            "actor",
            "SG",
            ClientAccessAction.DELETE_ACCOUNT
        );

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reason()).isEqualTo("CLIENT_UNAVAILABLE");
        assertThat(decision.action()).isEqualTo(ClientAccessAction.DELETE_ACCOUNT);
    }

    private ClientAccessDecisionService service(Optional<Client> result) {
        ClientRepository clients = (ClientRepository) Proxy.newProxyInstance(
            ClientRepository.class.getClassLoader(),
            new Class<?>[]{ClientRepository.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot")) {
                    assertThat(arguments).containsExactly("SG", "actor", clientId, ClientLifecycle.DELETED);
                    return result;
                }
                if (method.getName().equals("toString")) {
                    return "ClientRepositoryStub";
                }
                throw new UnsupportedOperationException(method.getName());
            }
        );
        return new ClientAccessDecisionService(clients, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}

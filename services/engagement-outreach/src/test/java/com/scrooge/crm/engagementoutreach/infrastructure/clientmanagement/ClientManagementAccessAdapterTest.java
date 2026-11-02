package com.scrooge.crm.engagementoutreach.infrastructure.clientmanagement;

import static com.scrooge.crm.engagementoutreach.domain.access.ClientAction.READ_OUTREACH_HISTORY;
import static com.scrooge.crm.engagementoutreach.domain.access.ClientAction.RECORD_OUTREACH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Client Management's access decision, for both actions, against a stub. */
class ClientManagementAccessAdapterTest {

    private static final String DECISIONS = IntegrationFixtures.DECISIONS;
    private static final UUID CLIENT = UUID.randomUUID();
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";

    private StubServer stub;
    private ClientManagementAccessAdapter adapter;

    @BeforeEach
    void start() throws Exception {
        stub = new StubServer();
        adapter = new ClientManagementAccessAdapter(new IntegrationClients(IntegrationFixtures.propertiesFor(stub)));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private void decides(boolean allowed, UUID clientId, String action) {
        stub.answer(DECISIONS, 200, """
                {"allowed":%s,"clientId":"%s","legalEntityId":"sg","action":"%s","reason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(allowed, clientId, action));
    }

    @ParameterizedTest
    @EnumSource(ClientAction.class)
    void allowedWhenClientManagementSaysSoForTheActionAsked(ClientAction action) {
        decides(true, CLIENT, action.name());

        assertThat(adapter.allows(MAYA, CLIENT, action)).isTrue();
        assertThat(stub.bodies(DECISIONS).getFirst()).contains("\"action\":\"" + action + "\"",
                "\"requestingActorId\":\"" + MAYA + "\"", "\"legalEntityId\":\"sg\"", CLIENT.toString());
    }

    @Test
    void deniedWhenNotAllowed() {
        decides(false, CLIENT, "READ_OUTREACH_HISTORY");

        assertThat(adapter.allows(MAYA, CLIENT, READ_OUTREACH_HISTORY)).isFalse();
    }

    @Test
    void anAnswerAboutAnotherClientIsNotAnAllowance() {
        decides(true, UUID.randomUUID(), "RECORD_OUTREACH");

        assertThat(adapter.allows(MAYA, CLIENT, RECORD_OUTREACH)).isFalse();
    }

    @Test
    void anAllowanceForAnotherActionIsNotAnAllowance() {
        decides(true, CLIENT, "RECORD_OUTREACH");

        assertThat(adapter.allows(MAYA, CLIENT, READ_OUTREACH_HISTORY)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"allowed\":true}",
        "{\"allowed\":true,\"legalEntityId\":\"OTHER\",\"action\":\"RECORD_OUTREACH\"}",
        "{\"allowed\":true,\"legalEntityId\":\"sg\",\"action\":\"READ_ACCOUNTS\"}"})
    void malformedOrMismatchedDecisionNeverGrantsAccess(String response) {
        stub.answer(DECISIONS, 200, response.replace("}", ",\"clientId\":\"" + CLIENT + "\",\"checkedAt\":\"2026-10-13T02:00:00Z\"}"));
        assertThat(adapter.allows(MAYA, CLIENT, RECORD_OUTREACH)).isFalse();
    }

    @Test
    void aTimeoutIsUnavailable() {
        decides(true, CLIENT, "RECORD_OUTREACH");
        adapter.allows(MAYA, CLIENT, RECORD_OUTREACH);   // token fetched
        stub.answer(DECISIONS, 200, "{}", Duration.ofMillis(1500));

        assertThatThrownBy(() -> adapter.allows(MAYA, CLIENT, RECORD_OUTREACH))
                .isInstanceOf(ClientAccessUnavailableException.class);
    }

    @Test
    void aServerErrorIsUnavailable() {
        stub.answer(DECISIONS, 502, "{}");

        assertThatThrownBy(() -> adapter.allows(MAYA, CLIENT, READ_OUTREACH_HISTORY))
                .isInstanceOf(ClientAccessUnavailableException.class);
    }
}

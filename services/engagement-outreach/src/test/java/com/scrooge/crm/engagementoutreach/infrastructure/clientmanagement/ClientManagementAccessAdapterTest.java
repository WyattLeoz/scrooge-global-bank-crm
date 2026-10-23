package com.scrooge.crm.engagementoutreach.infrastructure.clientmanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessUnavailableException;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The RECORD_OUTREACH decision against a stub Client Management. */
class ClientManagementAccessAdapterTest {

    private static final String DECISIONS = "/internal/v1/client-access-decisions";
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

    private void decides(boolean allowed, UUID clientId) {
        stub.answer(DECISIONS, 200, """
                {"allowed":%s,"clientId":"%s","legalEntityId":"sg","action":"RECORD_OUTREACH","reason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(allowed, clientId));
    }

    @Test
    void allowedWhenClientManagementSaysSo() {
        decides(true, CLIENT);

        assertThat(adapter.mayRecordOutreach(MAYA, CLIENT)).isTrue();
        assertThat(stub.bodies(DECISIONS).getFirst()).contains("\"action\":\"RECORD_OUTREACH\"",
                "\"requestingActorId\":\"" + MAYA + "\"", "\"legalEntityId\":\"sg\"", CLIENT.toString());
    }

    @Test
    void deniedWhenNotAllowed() {
        decides(false, CLIENT);

        assertThat(adapter.mayRecordOutreach(MAYA, CLIENT)).isFalse();
    }

    @Test
    void anAnswerAboutAnotherClientIsNotAnAllowance() {
        decides(true, UUID.randomUUID());

        assertThat(adapter.mayRecordOutreach(MAYA, CLIENT)).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "{\"allowed\":true}",
        "{\"allowed\":true,\"legalEntityId\":\"OTHER\",\"action\":\"RECORD_OUTREACH\"}",
        "{\"allowed\":true,\"legalEntityId\":\"sg\",\"action\":\"READ_ACCOUNTS\"}"})
    void malformedOrMismatchedDecisionNeverGrantsAccess(String response) {
        stub.answer(DECISIONS, 200, response.replace("}", ",\"clientId\":\"" + CLIENT + "\",\"checkedAt\":\"2026-10-13T02:00:00Z\"}"));
        assertThat(adapter.mayRecordOutreach(MAYA, CLIENT)).isFalse();
    }

    @Test
    void aTimeoutIsUnavailable() {
        decides(true, CLIENT);
        adapter.mayRecordOutreach(MAYA, CLIENT);   // token fetched
        stub.answer(DECISIONS, 200, "{}", Duration.ofMillis(1500));

        assertThatThrownBy(() -> adapter.mayRecordOutreach(MAYA, CLIENT))
                .isInstanceOf(ClientAccessUnavailableException.class);
    }

    @Test
    void aServerErrorIsUnavailable() {
        stub.answer(DECISIONS, 502, "{}");

        assertThatThrownBy(() -> adapter.mayRecordOutreach(MAYA, CLIENT))
                .isInstanceOf(ClientAccessUnavailableException.class);
    }
}

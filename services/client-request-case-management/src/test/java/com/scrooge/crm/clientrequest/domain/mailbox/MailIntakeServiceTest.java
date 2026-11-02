package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** The sync only finds and queues; sorting is {@link MailIntakeWorkerTest}. */
class MailIntakeServiceTest {

    private static final UUID MAYA = UUID.fromString("7d1f8f2e-2b7e-4a51-9a35-1a4f0c8e9b11");
    private static final ClientContact MEI = new ClientContact("client-7", "Lim Mei Ling", "mei@example.com");

    private final MailboxConnectionService connections = mock(MailboxConnectionService.class);
    private final MailboxPreferenceService preferences = mock(MailboxPreferenceService.class);
    private final GmailPort gmail = mock(GmailPort.class);
    private final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    private final CaseService cases = mock(CaseService.class);
    private final MailIntakeStore store = mock(MailIntakeStore.class);
    private final MailIntakeQueuePort queue = mock(MailIntakeQueuePort.class);
    private final MailIntakeService intake = new MailIntakeService(connections, preferences, gmail, directory, cases, store, queue,
        mock(PlatformTransactionManager.class), 50, 24);

    @BeforeEach
    void setUp() {
        when(connections.accessToken("agent-1")).thenReturn("token");
        when(preferences.forAgent("agent-1")).thenReturn(MailboxPreference.defaults("agent-1"));
        when(directory.myClients()).thenReturn(List.of(MEI));
        when(store.clients("agent-1")).thenReturn(List.of(MEI));
        when(cases.assigneeFor("agent-1")).thenReturn(MAYA);
    }

    @Test
    void fetchCopiesTheAgentsClientsThenQueuesOnlyNewEmails() {
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("m1", "m2", "m3"));
        when(cases.isImported("m1")).thenReturn(true);
        when(store.claim("agent-1", "m2")).thenReturn(true);
        when(store.claim("agent-1", "m3")).thenReturn(false);

        MailIntakeService.FetchResult result = intake.fetch("agent-1");

        var order = inOrder(directory, store, gmail);
        order.verify(directory).myClients();
        order.verify(store).refreshClients("agent-1", MAYA, List.of(MEI));
        order.verify(gmail).searchMessageIds(eq("token"), anyString(), anyInt());
        assertThat(result.scanned()).isEqualTo(3);
        assertThat(result.alreadyImported()).isEqualTo(1);
        assertThat(result.queued()).isEqualTo(1);
        assertThat(result.alreadyQueued()).isEqualTo(1);
        assertThat(result.query()).contains("from:(mei@example.com)");
        verify(queue).send("agent-1", "m2");
        verify(queue, never()).send("agent-1", "m3");
        verify(store, never()).claim("agent-1", "m1");
        // Nothing is read or sorted in the request.
        verify(gmail, never()).message(anyString(), anyString());
        verify(cases, never()).openFromEmail(any(), any(), any(), anyString(), any());
        verify(connections).recordFetch("agent-1");
    }

    @Test
    void fetchAsksTheAgentToConnectBeforeReadingTheirClients() {
        when(connections.accessToken("agent-1")).thenThrow(new MailboxException.NotConnected());

        assertThatThrownBy(() -> intake.fetch("agent-1")).isInstanceOf(MailboxException.NotConnected.class);

        verifyNoInteractions(directory, queue);
    }

    @Test
    void anAgentWithNoClientsIsNotSearched() {
        when(store.clients("agent-1")).thenReturn(List.of());

        MailIntakeService.FetchResult result = intake.sync("agent-1");

        assertThat(result.scanned()).isZero();
        verify(gmail, never()).searchMessageIds(anyString(), anyString(), anyInt());
    }

    @Test
    void anEmailThatCannotBeQueuedIsCountedAndTheRestStillGo() {
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("m1", "m2"));
        when(store.claim(eq("agent-1"), anyString())).thenReturn(true);
        doThrow(new IllegalStateException("queue down")).when(queue).send("agent-1", "m1");

        MailIntakeService.FetchResult result = intake.sync("agent-1");

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.queued()).isEqualTo(1);
        verify(queue).send("agent-1", "m2");
    }

    @Test
    void theFiveMinuteSyncSkipsWhenAnotherTaskHoldsTheLock() {
        when(store.trySyncLock()).thenReturn(false);

        assertThat(intake.syncAll()).isEqualTo(-1);

        verify(store, never()).agentsToSync(any());
        verifyNoInteractions(gmail, queue);
    }

    @Test
    void theFiveMinuteSyncReadsEveryRecentAgentAndOneNeedingReconnectionDoesNotStopTheRest() {
        when(store.trySyncLock()).thenReturn(true);
        when(store.agentsToSync(Duration.ofHours(24))).thenReturn(List.of("agent-0", "agent-1"));
        when(connections.accessToken("agent-0")).thenThrow(new MailboxException.Revoked(null));
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("m2"));
        when(store.claim("agent-1", "m2")).thenReturn(true);

        assertThat(intake.syncAll()).isEqualTo(1);

        verify(queue).send("agent-1", "m2");
        verifyNoInteractions(directory);
    }

    @Test
    void anAddressSharedByTwoClientsMatchesNeither() {
        assertThat(MailIntakeService.clientsByEmail(List.of(
            new ClientContact("a", "A", "family@example.com"),
            new ClientContact("b", "B", "FAMILY@example.com"),
            MEI))).containsOnlyKeys("mei@example.com");
    }
}

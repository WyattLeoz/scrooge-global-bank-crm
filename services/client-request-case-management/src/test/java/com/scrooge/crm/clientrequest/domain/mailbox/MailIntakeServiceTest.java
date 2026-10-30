package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MailIntakeServiceTest {

    private final MailboxConnectionService connections = mock(MailboxConnectionService.class);
    private final MailboxPreferenceService preferences = mock(MailboxPreferenceService.class);
    private final GmailPort gmail = mock(GmailPort.class);
    private final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    private final RequestClassifier classifier = mock(RequestClassifier.class);
    private final CaseService cases = mock(CaseService.class);
    private final com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService documents =
            mock(com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService.class);
    private final MailIntakeService intake = new MailIntakeService(connections, preferences, gmail, directory, classifier, cases, documents, 50);

    private static final ClientContact MEI = new ClientContact("client-7", "Lim Mei Ling", "mei@example.com");
    private static final Classification ADDRESS = new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.9, "", "m", false);

    @BeforeEach
    void setUp() {
        when(connections.accessToken("agent-1")).thenReturn("token");
        when(preferences.forAgent("agent-1")).thenReturn(MailboxPreference.defaults("agent-1"));
        when(directory.myClients()).thenReturn(List.of(MEI));
        when(classifier.classify(anyString(), anyString())).thenReturn(ADDRESS);
    }

    private static MailMessage mail(String id, String thread, String from) {
        return new MailMessage(id, thread, null, from, null, null, "Subject", "Body", Instant.EPOCH, List.of());
    }

    @Test
    void opensACaseOnlyForEmailsFromTheAgentsClients() {
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("m1", "m2", "m3"));
        when(cases.isImported("m1")).thenReturn(true);
        when(gmail.message("token", "m2")).thenReturn(mail("m2", "t2", "mei@example.com"));
        when(gmail.message("token", "m3")).thenReturn(mail("m3", "t3", "stranger@example.com"));
        when(cases.openCaseInThread(eq("agent-1"), anyString())).thenReturn(Optional.empty());
        when(cases.openFromEmail(any(), eq(MEI), eq(ADDRESS), eq("agent-1"))).thenReturn("CASE-2026-1001");

        MailIntakeService.FetchResult result = intake.fetch("agent-1");

        assertThat(result.scanned()).isEqualTo(3);
        assertThat(result.alreadyImported()).isEqualTo(1);
        assertThat(result.skippedNotClient()).isEqualTo(1);
        assertThat(result.createdCases()).containsExactly("CASE-2026-1001");
        assertThat(result.query()).contains("from:(mei@example.com)");
        verify(gmail, never()).message("token", "m1");
        verify(connections).recordFetch("agent-1");
    }

    @Test
    void calendarInvitationsNeverOpenACaseOrJoinOne() {
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("inv", "part", "acc"));
        when(gmail.message("token", "inv")).thenReturn(new MailMessage("inv", "t1", null, "mei@example.com", null, null,
            "Invitation: Card review @ Thu 5 Nov", "Join with Google Meet", Instant.EPOCH, List.of()));
        when(gmail.message("token", "part")).thenReturn(new MailMessage("part", "t2", null, "mei@example.com", null, null,
            "Card review", "See attached", Instant.EPOCH, List.of(), true));
        when(gmail.message("token", "acc")).thenReturn(new MailMessage("acc", "t3", null, "mei@example.com", null, null,
            "Accepted: Card review @ Thu 5 Nov", "Mei has accepted", Instant.EPOCH, List.of()));

        MailIntakeService.FetchResult result = intake.fetch("agent-1");

        assertThat(result.skippedCalendar()).isEqualTo(3);
        assertThat(result.skippedNotClient()).isZero();
        assertThat(result.createdCases()).isEmpty();
        assertThat(result.updatedCases()).isEmpty();
        verify(cases, never()).openFromEmail(any(), any(), any(), any());
        verify(cases, never()).recordClientReply(any(), any());
        verify(classifier, never()).classify(anyString(), anyString());
    }

    @Test
    void anOrdinaryEmailThatMentionsAnInvitationIsStillACase() {
        MailMessage mail = new MailMessage("m", "t", null, "mei@example.com", null, null, "Question about my invitation to the card event",
            "Body", Instant.EPOCH, List.of());

        assertThat(MailIntakeService.isCalendarInvitation(mail)).isFalse();
    }

    @Test
    void aClientReplyInAnOpenThreadIsAddedToThatCase() {
        RequestCase open = mock(RequestCase.class);
        when(open.clientEmail()).thenReturn("mei@example.com");
        when(open.caseNumber()).thenReturn("CASE-2026-1001");
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("m4"));
        MailMessage reply = mail("m4", "t1", "mei@example.com");
        when(gmail.message("token", "m4")).thenReturn(reply);
        when(cases.openCaseInThread("agent-1", "t1")).thenReturn(Optional.of(open));

        MailIntakeService.FetchResult result = intake.fetch("agent-1");

        assertThat(result.updatedCases()).containsExactly("CASE-2026-1001");
        assertThat(result.createdCases()).isEmpty();
        verify(cases).recordClientReply(open.id(), reply);
        verify(classifier, never()).classify(anyString(), anyString());
    }

    @Test
    void oneBrokenMessageDoesNotStopTheRest() {
        when(gmail.searchMessageIds(eq("token"), anyString(), anyInt())).thenReturn(List.of("bad", "m2"));
        when(gmail.message("token", "bad")).thenThrow(new IllegalStateException("unparseable"));
        when(gmail.message("token", "m2")).thenReturn(mail("m2", "t2", "mei@example.com"));
        when(cases.openCaseInThread(eq("agent-1"), anyString())).thenReturn(Optional.empty());
        when(cases.openFromEmail(any(), any(), any(), any())).thenReturn("CASE-2026-1002");

        MailIntakeService.FetchResult result = intake.fetch("agent-1");

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.createdCases()).containsExactly("CASE-2026-1002");
    }

    @Test
    void anAddressSharedByTwoClientsMatchesNeither() {
        assertThat(MailIntakeService.clientsByEmail(List.of(
            new ClientContact("a", "A", "family@example.com"),
            new ClientContact("b", "B", "FAMILY@example.com"),
            MEI))).containsOnlyKeys("mei@example.com");
    }
}

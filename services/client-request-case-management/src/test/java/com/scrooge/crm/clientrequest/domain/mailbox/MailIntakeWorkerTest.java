package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class MailIntakeWorkerTest {

    private static final UUID MAYA = UUID.fromString("7d1f8f2e-2b7e-4a51-9a35-1a4f0c8e9b11");
    private static final ClientContact MEI = new ClientContact("client-7", "Lim Mei Ling", "mei@example.com");
    private static final Classification ADDRESS = new Classification(RequestCategory.PERSONAL_DETAILS_CHANGE, 0.9, "", "m", false);

    private final MailboxConnectionService connections = mock(MailboxConnectionService.class);
    private final MailIntakeStore store = mock(MailIntakeStore.class);
    private final GmailPort gmail = mock(GmailPort.class);
    private final RequestClassifier classifier = mock(RequestClassifier.class);
    private final CaseService cases = mock(CaseService.class);
    private final DocumentReadingService documents = mock(DocumentReadingService.class);
    private final MailIntakeWorker worker = new MailIntakeWorker(connections, store, gmail, classifier, cases, documents);

    @BeforeEach
    void setUp() {
        when(connections.accessToken("agent-1")).thenReturn("token");
        when(store.userId("agent-1")).thenReturn(Optional.of(MAYA));
        when(store.clients("agent-1")).thenReturn(List.of(MEI));
        when(classifier.classify(anyString(), anyString())).thenReturn(ADDRESS);
        when(cases.openCaseInThread(eq(MAYA), anyString())).thenReturn(Optional.empty());
    }

    private static MailMessage mail(String id, String thread, String from) {
        return new MailMessage(id, thread, null, from, null, null, "Subject", "Body", Instant.EPOCH, List.of());
    }

    @Test
    void anEmailFromTheAgentsClientOpensACaseAssignedToThem() {
        when(gmail.message("token", "m2")).thenReturn(mail("m2", "t2", "mei@example.com"));

        assertThat(worker.process("agent-1", "m2")).isEqualTo(MailIntakeWorker.Outcome.CREATED);

        verify(cases).openFromEmail(any(), eq(MEI), eq(ADDRESS), eq("agent-1"), eq(MAYA));
        verify(store).finish("m2", "CREATED");
    }

    @Test
    void anEmailFromAStrangerIsLeftAloneAndNeverClassified() {
        when(gmail.message("token", "m3")).thenReturn(mail("m3", "t3", "stranger@example.com"));

        assertThat(worker.process("agent-1", "m3")).isEqualTo(MailIntakeWorker.Outcome.NOT_CLIENT);

        verify(classifier, never()).classify(anyString(), anyString());
        verify(store).finish("m3", "NOT_CLIENT");
    }

    @Test
    void aSecondDeliveryOfAnImportedEmailDoesNothing() {
        when(cases.isImported("m1")).thenReturn(true);

        assertThat(worker.process("agent-1", "m1")).isEqualTo(MailIntakeWorker.Outcome.ALREADY_IMPORTED);

        verify(gmail, never()).message(anyString(), anyString());
        verify(classifier, never()).classify(anyString(), anyString());
    }

    @Test
    void twoDeliveriesRacingEndAsOneCase() {
        when(gmail.message("token", "m2")).thenReturn(mail("m2", "t2", "mei@example.com"));
        when(cases.openFromEmail(any(), any(), any(), anyString(), any())).thenThrow(new DataIntegrityViolationException("uq_case_message_gmail"));

        assertThat(worker.process("agent-1", "m2")).isEqualTo(MailIntakeWorker.Outcome.ALREADY_IMPORTED);

        verify(store).finish("m2", "ALREADY_IMPORTED");
    }

    @Test
    void calendarInvitationsNeverOpenACaseOrJoinOne() {
        when(gmail.message("token", "inv")).thenReturn(new MailMessage("inv", "t1", null, "mei@example.com", null, null,
            "Invitation: Card review @ Thu 5 Nov", "Join with Google Meet", Instant.EPOCH, List.of()));
        when(gmail.message("token", "part")).thenReturn(new MailMessage("part", "t2", null, "mei@example.com", null, null,
            "Card review", "See attached", Instant.EPOCH, List.of(), true));
        when(gmail.message("token", "acc")).thenReturn(new MailMessage("acc", "t3", null, "mei@example.com", null, null,
            "Accepted: Card review @ Thu 5 Nov", "Mei has accepted", Instant.EPOCH, List.of()));

        assertThat(List.of(worker.process("agent-1", "inv"), worker.process("agent-1", "part"), worker.process("agent-1", "acc")))
            .containsOnly(MailIntakeWorker.Outcome.CALENDAR);

        verify(cases, never()).openFromEmail(any(), any(), any(), anyString(), any());
        verify(cases, never()).recordClientReply(any(), any());
        verify(classifier, never()).classify(anyString(), anyString());
    }

    @Test
    void anOrdinaryEmailThatMentionsAnInvitationIsStillACase() {
        MailMessage mail = new MailMessage("m", "t", null, "mei@example.com", null, null, "Question about my invitation to the card event",
            "Body", Instant.EPOCH, List.of());

        assertThat(MailIntakeWorker.isCalendarInvitation(mail)).isFalse();
    }

    @Test
    void aClientReplyInAnOpenThreadIsAddedToThatCase() {
        RequestCase open = mock(RequestCase.class);
        when(open.clientEmail()).thenReturn("mei@example.com");
        MailMessage reply = mail("m4", "t1", "mei@example.com");
        when(gmail.message("token", "m4")).thenReturn(reply);
        when(cases.openCaseInThread(MAYA, "t1")).thenReturn(Optional.of(open));

        assertThat(worker.process("agent-1", "m4")).isEqualTo(MailIntakeWorker.Outcome.UPDATED);

        verify(cases).recordClientReply(open.id(), reply);
        verify(classifier, never()).classify(anyString(), anyString());
    }

    @Test
    void aModelOrGmailFailureIsThrownSoTheQueueDeliversItAgain() {
        when(gmail.message("token", "m2")).thenReturn(mail("m2", "t2", "mei@example.com"));
        when(classifier.classify(anyString(), anyString())).thenThrow(new IllegalStateException("throttled"));

        assertThatThrownBy(() -> worker.process("agent-1", "m2")).isInstanceOf(IllegalStateException.class);

        verify(store, never()).finish(anyString(), anyString());
    }

    @Test
    void aDisconnectedMailboxIsNotTriedAgainAndNotMarkedFinished() {
        when(connections.accessToken("agent-1")).thenThrow(new MailboxException.Revoked(null));

        assertThat(worker.process("agent-1", "m2")).isEqualTo(MailIntakeWorker.Outcome.NOT_CONNECTED);

        verify(store, never()).finish(anyString(), anyString());
    }
}

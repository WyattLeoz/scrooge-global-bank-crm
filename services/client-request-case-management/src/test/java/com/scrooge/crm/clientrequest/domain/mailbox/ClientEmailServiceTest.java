package com.scrooge.crm.clientrequest.domain.mailbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ClientEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-02T01:00:00Z");
    private static final ClientContact MEI = new ClientContact("6be302d5-0a47-4b51-afa9-2a2f20c92d7c", "Mei Ling Lim", "mei@example.com");

    private final ClientDirectoryPort directory = mock(ClientDirectoryPort.class);
    private final MailboxConnectionService connections = mock(MailboxConnectionService.class);
    private final GmailPort gmail = mock(GmailPort.class);
    private final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
    private final ClientEmailService service =
        new ClientEmailService(directory, connections, gmail, audits, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(connections.accessToken("agent-1")).thenReturn("token");
        when(connections.emailAddress("agent-1")).thenReturn(Optional.of("maya@bank.example"));
    }

    @Test
    void sendsANewEmailFromTheAgentsGmailToTheClientsCurrentAddressAndAuditsWithoutContent() {
        when(directory.myClient(MEI.clientId())).thenReturn(Optional.of(MEI));
        when(gmail.send(anyString(), any())).thenReturn("gmail-123");

        ClientEmailService.Sent sent = service.send("agent-1", MEI.clientId(), "  Happy birthday  ", "Hi Mei Ling,\n\nHappy birthday!\n");

        ArgumentCaptor<GmailPort.OutgoingMail> mail = ArgumentCaptor.forClass(GmailPort.OutgoingMail.class);
        verify(gmail).send(org.mockito.ArgumentMatchers.eq("token"), mail.capture());
        assertThat(mail.getValue()).isEqualTo(new GmailPort.OutgoingMail(
            "maya@bank.example", "mei@example.com", "Happy birthday", "Hi Mei Ling,\n\nHappy birthday!", null, null));
        assertThat(sent).isEqualTo(new ClientEmailService.Sent("gmail-123", "mei@example.com", NOW));

        ArgumentCaptor<AuditOutbox> audit = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("CASE_CLIENT_EMAIL_SENT");
        assertThat(audit.getValue().caseId()).isNull();
        assertThat(audit.getValue().clientId()).isEqualTo(MEI.clientId());
        assertThat(audit.getValue().actorId()).isEqualTo("agent-1");
        assertThat(audit.getValue().idempotencyKey()).startsWith("client-email:");
    }

    @Test
    void aClientTheAgentCannotSeeIsRefusedBeforeGmailIsUsed() {
        when(directory.myClient("someone-else")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.send("agent-1", "someone-else", "Hello", "Hi"))
            .isInstanceOf(CaseAccessDeniedException.class);
        verify(gmail, never()).send(anyString(), any());
        verify(audits, never()).save(any());
    }

    @Test
    void anEmptySubjectOrBodyIsRefused() {
        assertThatThrownBy(() -> service.send("agent-1", MEI.clientId(), " ", "Hi"))
            .isInstanceOf(CaseValidationException.class);
        assertThatThrownBy(() -> service.send("agent-1", MEI.clientId(), "Hello", "\n "))
            .isInstanceOf(CaseValidationException.class);
        verify(directory, never()).myClient(anyString());
    }

    @Test
    void anAgentWithoutGmailGetsNotConnectedAndNothingIsAudited() {
        when(directory.myClient(MEI.clientId())).thenReturn(Optional.of(MEI));
        when(connections.emailAddress("agent-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.send("agent-1", MEI.clientId(), "Hello", "Hi"))
            .isInstanceOf(MailboxException.NotConnected.class);
        verify(audits, never()).save(any());
    }
}

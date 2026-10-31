package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.CaseAccessDeniedException;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * A new email from the agent's own Gmail to one of their clients, outside any case: a birthday note
 * or a check-in from a reminder. The agent writes and sends it; nothing here sends on its own.
 */
@Service
public class ClientEmailService {

    static final int MAX_SUBJECT_CHARS = 200;
    static final int MAX_BODY_CHARS = 20_000;

    private final ClientDirectoryPort directory;
    private final MailboxConnectionService connections;
    private final GmailPort gmail;
    private final AuditOutboxRepository audits;
    private final Clock clock;

    public ClientEmailService(ClientDirectoryPort directory, MailboxConnectionService connections, GmailPort gmail,
                              AuditOutboxRepository audits, Clock clock) {
        this.directory = directory;
        this.connections = connections;
        this.gmail = gmail;
        this.audits = audits;
        this.clock = clock;
    }

    public record Sent(String messageId, String to, Instant sentAt) {
    }

    /**
     * Sends to the client's email address as Client Management holds it now, read with the agent's own
     * credentials, so only the agent's own clients can be emailed. Audited without subject or body.
     */
    public Sent send(String agentId, String clientId, String subject, String body) {
        String title = subject == null ? "" : subject.strip();
        String text = body == null ? "" : body.strip();
        if (title.isEmpty()) {
            throw new CaseValidationException("subject", "Add a subject");
        }
        if (title.length() > MAX_SUBJECT_CHARS) {
            throw new CaseValidationException("subject", "A subject may be up to " + MAX_SUBJECT_CHARS + " characters");
        }
        if (text.isEmpty()) {
            throw new CaseValidationException("body", "Write the email first");
        }
        if (text.length() > MAX_BODY_CHARS) {
            throw new CaseValidationException("body", "An email may be up to " + MAX_BODY_CHARS + " characters");
        }
        ClientContact client = directory.myClient(clientId)
            .orElseThrow(() -> new CaseAccessDeniedException(agentId, clientId));
        String accessToken = connections.accessToken(agentId);
        String from = connections.emailAddress(agentId).orElseThrow(MailboxException.NotConnected::new);
        String messageId = gmail.send(accessToken, new GmailPort.OutgoingMail(from, client.email(), title, text, null, null));
        Instant sentAt = clock.instant();
        audits.save(AuditOutbox.clientEmailSent(client.clientId(), agentId, sentAt));
        return new Sent(messageId, client.email(), sentAt);
    }
}

package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.CaseAttachment;
import com.scrooge.crm.clientrequest.domain.CaseDetail;
import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Mail actions on a case: replying to the client, and opening an attachment the client sent. */
@Service
public class CaseMailService {

    static final int MAX_REPLY_CHARS = 20_000;

    private final CaseService cases;
    private final MailboxConnectionService connections;
    private final GmailPort gmail;
    private final com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService documents;

    public CaseMailService(CaseService cases, MailboxConnectionService connections, GmailPort gmail,
                           com.scrooge.crm.clientrequest.domain.documents.DocumentReadingService documents) {
        this.cases = cases;
        this.connections = connections;
        this.gmail = gmail;
        this.documents = documents;
    }

    /** Reads (or reads again) one attachment on a case and returns the updated case. */
    public CaseDetail readAttachment(String caseNumber, String agentId, UUID attachmentId) {
        if (!documents.isEnabled()) {
            throw new CaseValidationException("attachmentId", "Document reading is not switched on for this environment");
        }
        CaseAttachment attachment = cases.attachment(caseNumber, agentId, attachmentId);
        CaseDetail detail = cases.get(caseNumber, agentId);
        var requestCase = detail.view().requestCase();
        // The client's request, and the email that carried this file when it came in a later reply.
        String emailText = requestCase.details() + detail.messages().stream()
            .filter(m -> m.gmailMessageId().equals(attachment.gmailMessageId()) && !m.bodyText().strip().equals(requestCase.details().strip()))
            .map(m -> "\n\n" + m.bodyText()).findFirst().orElse("");
        documents.read(attachment, requestCase.category(), requestCase.subject(), emailText, requestCase.clientName(), connections.accessToken(agentId));
        return cases.get(caseNumber, agentId);
    }

    /**
     * Sends the reply from the agent's own Gmail, in the client's thread, then records it on the case.
     * If Gmail fails nothing is recorded, so the case never claims a reply that was not sent.
     */
    public CaseDetail reply(String caseNumber, String agentId, String body) {
        if (body == null || body.isBlank()) {
            throw new CaseValidationException("body", "Write a reply first");
        }
        if (body.length() > MAX_REPLY_CHARS) {
            throw new CaseValidationException("body", "A reply may be up to " + MAX_REPLY_CHARS + " characters");
        }
        CaseService.ReplyTarget target = cases.replyTarget(caseNumber, agentId);
        String accessToken = connections.accessToken(agentId);
        String from = connections.emailAddress(agentId).orElseThrow(MailboxException.NotConnected::new);
        String text = body.strip();
        String sentId = gmail.send(accessToken,
            new GmailPort.OutgoingMail(from, target.to(), target.subject(), text, target.threadId(), target.inReplyTo()));
        return cases.recordReply(caseNumber, agentId, target, new CaseService.SentMail(sentId, from), text);
    }

    public record AttachmentContent(String filename, String mimeType, byte[] bytes) {
    }

    public AttachmentContent attachment(String caseNumber, String agentId, UUID attachmentId) {
        CaseAttachment attachment = cases.attachment(caseNumber, agentId, attachmentId);
        byte[] bytes = gmail.attachment(connections.accessToken(agentId), attachment.gmailMessageId(), attachment.gmailAttachmentId());
        return new AttachmentContent(attachment.filename(), attachment.mimeType(), bytes);
    }
}

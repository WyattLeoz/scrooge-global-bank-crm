package com.scrooge.crm.clientrequest.domain;

import java.time.Instant;
import java.util.List;

/**
 * One email as read from the agent's mailbox, already reduced to what a case needs: plain text only,
 * attachments described but not downloaded.
 *
 * @param fromAddress the sender's address, lower-cased, without the display name
 * @param hasCalendarPart true when the message carries a text/calendar part, as Google Calendar invitations and replies do
 */
public record MailMessage(
    String id,
    String threadId,
    String rfcMessageId,
    String fromAddress,
    String fromName,
    String toAddress,
    String subject,
    String bodyText,
    Instant receivedAt,
    List<Attachment> attachments,
    boolean hasCalendarPart
) {

    public MailMessage {
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public MailMessage(String id, String threadId, String rfcMessageId, String fromAddress, String fromName, String toAddress,
                       String subject, String bodyText, Instant receivedAt, List<Attachment> attachments) {
        this(id, threadId, rfcMessageId, fromAddress, fromName, toAddress, subject, bodyText, receivedAt, attachments, false);
    }

    public record Attachment(String attachmentId, String filename, String mimeType, long sizeBytes) {
    }
}

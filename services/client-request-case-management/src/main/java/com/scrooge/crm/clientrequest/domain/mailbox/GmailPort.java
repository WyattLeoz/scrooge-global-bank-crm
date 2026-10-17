package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.MailMessage;
import java.util.List;

/** The Gmail API calls intake and replies need, always made with the agent's own access token. */
public interface GmailPort {

    /** Ids of messages matching a Gmail search query, newest first. */
    List<String> searchMessageIds(String accessToken, String query, int max);

    MailMessage message(String accessToken, String messageId);

    byte[] attachment(String accessToken, String messageId, String attachmentId);

    /** Sends a plain-text reply in {@code threadId}. Returns the sent message's Gmail id. */
    String send(String accessToken, OutgoingMail mail);

    /**
     * @param inReplyTo the RFC 5322 Message-ID being answered, or null
     */
    record OutgoingMail(String from, String to, String subject, String body, String threadId, String inReplyTo) {
    }
}

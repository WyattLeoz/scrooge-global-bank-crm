package com.scrooge.crm.clientrequest.domain.mailbox;

/**
 * Where a sync puts each new Gmail message for {@link MailIntakeWorker} to sort: the case-intake SQS queue when deployed,
 * a background thread in this process otherwise. A message names the agent and Gmail's id, never the email.
 */
public interface MailIntakeQueuePort {

    void send(String agentId, String gmailMessageId);
}

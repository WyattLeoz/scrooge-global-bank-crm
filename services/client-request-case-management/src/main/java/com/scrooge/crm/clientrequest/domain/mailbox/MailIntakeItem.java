package com.scrooge.crm.clientrequest.domain.mailbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * A Gmail message a sync put on the case-intake queue, and how sorting it ended. Holds the agent and Gmail's id only,
 * never the email. Written by {@link MailIntakeItemRepository#claim} so two syncs never queue the same message.
 */
@Entity
@Table(name = "mail_intake_item")
public class MailIntakeItem {

    @Id
    @Column(name = "gmail_message_id")
    private String gmailMessageId;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "enqueued_at", nullable = false)
    private Instant enqueuedAt;

    @Column(name = "enqueue_count", nullable = false)
    private int enqueueCount;

    @Column(name = "finished_at")
    private Instant finishedAt;

    private String outcome;

    protected MailIntakeItem() {
    }

    public String gmailMessageId() {
        return gmailMessageId;
    }

    public String agentId() {
        return agentId;
    }

    public int enqueueCount() {
        return enqueueCount;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public String outcome() {
        return outcome;
    }
}

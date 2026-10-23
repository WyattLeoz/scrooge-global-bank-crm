package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One use of Draft reply, and how much of it the agent changed if they then sent a reply. The text is kept
 * only to measure that change; the lake exports everything else.
 */
@Entity
@Table(name = "reply_draft_use")
public class ReplyDraftUse {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "generated_by", nullable = false, updatable = false)
    private String generatedBy;

    @Column(updatable = false)
    private String model;

    @Column(updatable = false)
    private String fallback;

    @Column(name = "warning_count", nullable = false, updatable = false)
    private int warningCount;

    @Column(name = "draft_text", nullable = false, updatable = false, columnDefinition = "text")
    private String draftText;

    @Column(name = "drafted_at", nullable = false, updatable = false)
    private Instant draftedAt;

    @Column(name = "reply_message_id")
    private UUID replyMessageId;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "changed_percent")
    private Integer changedPercent;

    protected ReplyDraftUse() {
    }

    public ReplyDraftUse(UUID caseId, String agentId, String generatedBy, String model, String fallback, int warningCount,
                         String draftText, Instant draftedAt) {
        this.caseId = caseId;
        this.agentId = agentId;
        this.generatedBy = generatedBy;
        this.model = model;
        this.fallback = fallback;
        this.warningCount = warningCount;
        this.draftText = draftText;
        this.draftedAt = draftedAt;
    }

    /** The reply the agent sent after this draft, and how much of the draft it changed. */
    public void sent(UUID messageId, String reply, Instant at) {
        this.replyMessageId = messageId;
        this.sentAt = at;
        this.changedPercent = ReplyChange.percent(draftText, reply);
    }

    public UUID caseId() {
        return caseId;
    }

    public String generatedBy() {
        return generatedBy;
    }

    public String fallback() {
        return fallback;
    }

    public UUID replyMessageId() {
        return replyMessageId;
    }

    public Instant sentAt() {
        return sentAt;
    }

    public Integer changedPercent() {
        return changedPercent;
    }
}

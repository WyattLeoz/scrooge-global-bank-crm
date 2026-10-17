package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An email on a case: the client's request, a later client reply, or a reply the agent sent from the case. */
@Entity
@Table(name = "case_message")
public class CaseMessage {

    public enum Direction {
        INBOUND,
        OUTBOUND
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Direction direction;

    @Column(name = "gmail_message_id", nullable = false, updatable = false)
    private String gmailMessageId;

    @Column(name = "rfc_message_id", updatable = false)
    private String rfcMessageId;

    @Column(name = "from_address", nullable = false, updatable = false)
    private String fromAddress;

    @Column(name = "to_address", updatable = false)
    private String toAddress;

    @Column(updatable = false)
    private String subject;

    @Column(name = "body_text", nullable = false, updatable = false, columnDefinition = "text")
    private String bodyText;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "sent_by", updatable = false)
    private String sentBy;

    protected CaseMessage() {
    }

    private CaseMessage(UUID caseId, Direction direction, String gmailMessageId, String rfcMessageId, String fromAddress,
                        String toAddress, String subject, String bodyText, Instant occurredAt, String sentBy) {
        this.caseId = caseId;
        this.direction = direction;
        this.gmailMessageId = gmailMessageId;
        this.rfcMessageId = rfcMessageId;
        this.fromAddress = fromAddress;
        this.toAddress = toAddress;
        this.subject = subject;
        this.bodyText = bodyText;
        this.occurredAt = occurredAt;
        this.sentBy = sentBy;
    }

    public static CaseMessage inbound(UUID caseId, MailMessage mail) {
        return new CaseMessage(caseId, Direction.INBOUND, mail.id(), mail.rfcMessageId(), mail.fromAddress(), mail.toAddress(),
            mail.subject(), mail.bodyText(), mail.receivedAt(), null);
    }

    public static CaseMessage outbound(UUID caseId, String gmailMessageId, String fromAddress, String toAddress, String subject,
                                       String bodyText, Instant sentAt, String agentId) {
        return new CaseMessage(caseId, Direction.OUTBOUND, gmailMessageId, null, fromAddress, toAddress, subject, bodyText, sentAt, agentId);
    }

    public UUID id() {
        return id;
    }

    public UUID caseId() {
        return caseId;
    }

    public Direction direction() {
        return direction;
    }

    public String gmailMessageId() {
        return gmailMessageId;
    }

    public String rfcMessageId() {
        return rfcMessageId;
    }

    public String fromAddress() {
        return fromAddress;
    }

    public String toAddress() {
        return toAddress;
    }

    public String subject() {
        return subject;
    }

    public String bodyText() {
        return bodyText;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public String sentBy() {
        return sentBy;
    }
}

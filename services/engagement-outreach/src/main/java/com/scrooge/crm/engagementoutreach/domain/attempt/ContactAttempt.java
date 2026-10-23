package com.scrooge.crm.engagementoutreach.domain.attempt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One logged contact with a client. Append-only: attempts are never edited or deleted, and the
 * engagement state is derived from them (ADR 0003).
 */
@Entity
@Table(name = "contact_attempt")
public class ContactAttempt {

    @Id
    private UUID attemptId;

    private UUID clientId;

    private String agentId;

    private UUID campaignId;

    @Enumerated(EnumType.STRING)
    private Direction direction;

    @Enumerated(EnumType.STRING)
    private Channel channel;

    @Enumerated(EnumType.STRING)
    private Purpose purpose;

    @Enumerated(EnumType.STRING)
    private Outcome outcome;

    /** Reporting only; never a rule input. */
    private Integer durationSec;

    private String notes;

    /** Set exactly when the outcome is CALLBACK_REQUESTED. */
    private Instant callbackAt;

    /** When the contact happened. May be up to 30 days before {@link #recordedAt}. */
    private Instant occurredAt;

    private Instant recordedAt;

    private String recordedBy;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer priorityScoreAtContact;

    private String priorityTierAtContact;

    /** Soft rule violations the agent acknowledged when logging (ADR 0005). */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> ruleOverrideCodes;

    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "source")
    private AttemptSource source;

    protected ContactAttempt() {
    }

    public ContactAttempt(UUID attemptId, UUID clientId, String agentId, UUID campaignId, Direction direction,
            Channel channel, Purpose purpose, Outcome outcome, Integer durationSec, String notes, Instant callbackAt,
            Instant occurredAt, Instant recordedAt, String recordedBy, Integer priorityScoreAtContact,
            String priorityTierAtContact, List<String> ruleOverrideCodes, String idempotencyKey,
            AttemptSource source) {
        this.attemptId = attemptId;
        this.clientId = clientId;
        this.agentId = agentId;
        this.campaignId = campaignId;
        this.direction = direction;
        this.channel = channel;
        this.purpose = purpose;
        this.outcome = outcome;
        this.durationSec = durationSec;
        this.notes = notes;
        this.callbackAt = callbackAt;
        this.occurredAt = occurredAt;
        this.recordedAt = recordedAt;
        this.recordedBy = recordedBy;
        this.priorityScoreAtContact = priorityScoreAtContact;
        this.priorityTierAtContact = priorityTierAtContact;
        this.ruleOverrideCodes = List.copyOf(ruleOverrideCodes);
        this.idempotencyKey = idempotencyKey;
        this.source = source;
    }

    /**
     * Records the priority the client had in this attempt's campaign when it was made. Only for
     * attempts that never had one (seeded history); attempts are otherwise immutable.
     */
    public void assignPriorityAtContact(int score, String tier) {
        if (priorityScoreAtContact != null) {
            throw new IllegalStateException("Priority at contact is already recorded for " + attemptId);
        }
        this.priorityScoreAtContact = score;
        this.priorityTierAtContact = tier;
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getAgentId() {
        return agentId;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public Direction getDirection() {
        return direction;
    }

    public Channel getChannel() {
        return channel;
    }

    public Purpose getPurpose() {
        return purpose;
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public Integer getDurationSec() {
        return durationSec;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getCallbackAt() {
        return callbackAt;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public Instant getRecordedAt() {
        return recordedAt;
    }

    public String getRecordedBy() {
        return recordedBy;
    }

    public Integer getPriorityScoreAtContact() {
        return priorityScoreAtContact;
    }

    public String getPriorityTierAtContact() {
        return priorityTierAtContact;
    }

    public List<String> getRuleOverrideCodes() {
        return List.copyOf(ruleOverrideCodes);
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public AttemptSource getSource() {
        return source;
    }
}

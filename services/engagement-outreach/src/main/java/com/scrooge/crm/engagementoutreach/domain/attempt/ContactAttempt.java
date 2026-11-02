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

/** One logged contact with a client. Append-only: attempts are never edited or deleted. */
@Entity
@Table(name = "contact_attempt")
public class ContactAttempt {

    @Id
    private UUID attemptId;

    private UUID clientId;

    /** Null only on rows the previous release wrote; read as the configured legal entity. */
    private String legalEntityId;

    private String agentId;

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

    /** Soft rule violations the agent acknowledged when logging. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> ruleOverrideCodes;

    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "source")
    private AttemptSource source;

    protected ContactAttempt() {
    }

    public ContactAttempt(UUID attemptId, UUID clientId, String legalEntityId, String agentId, Direction direction,
            Channel channel, Purpose purpose, Outcome outcome, Integer durationSec, String notes, Instant callbackAt,
            Instant occurredAt, Instant recordedAt, String recordedBy, List<String> ruleOverrideCodes,
            String idempotencyKey, AttemptSource source) {
        this.attemptId = attemptId;
        this.clientId = clientId;
        this.legalEntityId = legalEntityId;
        this.agentId = agentId;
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
        this.ruleOverrideCodes = List.copyOf(ruleOverrideCodes);
        this.idempotencyKey = idempotencyKey;
        this.source = source;
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getLegalEntityId() {
        return legalEntityId;
    }

    public String getAgentId() {
        return agentId;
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

package com.scrooge.crm.engagementoutreach.domain.engagement;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Append-only history of engagement state changes. {@code occurredAt} is never backdated. */
@Entity
@Table(name = "engagement_transition")
public class EngagementTransition {

    @Id
    private UUID transitionId;

    private UUID clientId;

    @Enumerated(EnumType.STRING)
    private EngagementState fromState;

    @Enumerated(EnumType.STRING)
    private EngagementState toState;

    /** For example {@code INACTIVITY_6M} or {@code CONTACT_REACHED}; the full list is in spec §5. */
    private String reasonCode;

    private String reasonText;

    /** A CRM user id, or {@code system:evaluator} / {@code system:sync}. */
    private String triggeredBy;

    private UUID sourceAttemptId;

    private Instant occurredAt;

    protected EngagementTransition() {
    }

    public EngagementTransition(UUID transitionId, UUID clientId, EngagementState fromState, EngagementState toState,
            String reasonCode, String reasonText, String triggeredBy, UUID sourceAttemptId, Instant occurredAt) {
        this.transitionId = transitionId;
        this.clientId = clientId;
        this.fromState = fromState;
        this.toState = toState;
        this.reasonCode = reasonCode;
        this.reasonText = reasonText;
        this.triggeredBy = triggeredBy;
        this.sourceAttemptId = sourceAttemptId;
        this.occurredAt = occurredAt;
    }

    public UUID getTransitionId() {
        return transitionId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public EngagementState getFromState() {
        return fromState;
    }

    public EngagementState getToState() {
        return toState;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public String getReasonText() {
        return reasonText;
    }

    public String getTriggeredBy() {
        return triggeredBy;
    }

    public UUID getSourceAttemptId() {
        return sourceAttemptId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}

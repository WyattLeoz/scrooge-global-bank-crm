package com.scrooge.crm.engagementoutreach.domain.campaign;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Materialised result of rules, criteria and score for one (campaign, client) pair. Queues read
 * this table; it is rewritten whenever its inputs change (spec §8.5).
 */
@Entity
@Table(name = "campaign_membership")
public class CampaignMembership {

    @EmbeddedId
    private Id id;

    /** Copied from the client snapshot so queue queries need no join. */
    private String owningAgentId;

    @Enumerated(EnumType.STRING)
    private MembershipStatus status;

    private String statusReason;

    /** When a LIMITED or CALLBACK_HELD client becomes contactable again. */
    private Instant availableFrom;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer priorityScore;

    @Enumerated(EnumType.STRING)
    private PriorityTier priorityTier;

    /** The top three scoring factors. */
    @JdbcTypeCode(SqlTypes.JSON)
    private List<PriorityReason> reasons;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    private int outboundAttempts;

    private Instant firstEligibleAt;

    private Instant evaluatedAt;

    protected CampaignMembership() {
    }

    public CampaignMembership(Id id, String owningAgentId, MembershipStatus status, String statusReason,
            Instant availableFrom, Integer priorityScore, PriorityTier priorityTier, List<PriorityReason> reasons,
            int outboundAttempts, Instant firstEligibleAt, Instant evaluatedAt) {
        this.id = id;
        this.owningAgentId = owningAgentId;
        this.status = status;
        this.statusReason = statusReason;
        this.availableFrom = availableFrom;
        this.priorityScore = priorityScore;
        this.priorityTier = priorityTier;
        this.reasons = List.copyOf(reasons);
        this.outboundAttempts = outboundAttempts;
        this.firstEligibleAt = firstEligibleAt;
        this.evaluatedAt = evaluatedAt;
    }

    /** A row not evaluated yet; {@link #apply} fills it. */
    public static CampaignMembership newFor(Id id, String owningAgentId, Instant now) {
        return new CampaignMembership(id, owningAgentId, MembershipStatus.INELIGIBLE, null, null, null, null, List.of(), 0,
                null, now);
    }

    /**
     * Stores a fresh evaluation. {@code firstEligibleAt} is set the first time the client is
     * ELIGIBLE and never changes after that.
     *
     * @param score null when the status is not scored (SUPPRESSED, INELIGIBLE)
     */
    public void apply(MembershipStatus status, String statusReason, Instant availableFrom, Integer score,
            PriorityTier tier, List<PriorityReason> reasons, int outboundAttempts, String owningAgentId, Instant now) {
        this.status = status;
        this.statusReason = statusReason;
        this.availableFrom = availableFrom;
        this.priorityScore = score;
        this.priorityTier = tier;
        this.reasons = List.copyOf(reasons);
        this.outboundAttempts = outboundAttempts;
        this.owningAgentId = owningAgentId;
        if (status == MembershipStatus.ELIGIBLE && firstEligibleAt == null) {
            firstEligibleAt = now;
        }
        this.evaluatedAt = now;
    }

    public Id getId() {
        return id;
    }

    public String getOwningAgentId() {
        return owningAgentId;
    }

    public MembershipStatus getStatus() {
        return status;
    }

    public String getStatusReason() {
        return statusReason;
    }

    public Instant getAvailableFrom() {
        return availableFrom;
    }

    public Integer getPriorityScore() {
        return priorityScore;
    }

    public PriorityTier getPriorityTier() {
        return priorityTier;
    }

    public List<PriorityReason> getReasons() {
        return List.copyOf(reasons);
    }

    public int getOutboundAttempts() {
        return outboundAttempts;
    }

    public Instant getFirstEligibleAt() {
        return firstEligibleAt;
    }

    public Instant getEvaluatedAt() {
        return evaluatedAt;
    }

    @Embeddable
    public record Id(UUID campaignId, UUID clientId) implements Serializable {
    }
}

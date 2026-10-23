package com.scrooge.crm.engagementoutreach.domain.engagement;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Cached output of the engagement calculation for one client (ADR 0003). Recomputable from
 * attempts and closures at any time. The row also serves as the per-client write lock.
 */
@Entity
@Table(name = "engagement_state")
public class ClientEngagement {

    @Id
    private UUID clientId;

    @Enumerated(EnumType.STRING)
    private EngagementState state;

    private Instant stateSince;

    private Instant lastActivityAt;

    private Instant lastSuccessfulContactAt;

    private Instant lastAttemptAt;

    private int failedAttemptsSinceDormant;

    private Instant cooldownUntil;

    private Instant computedAt;

    @Version
    private Long recordVersion;

    protected ClientEngagement() {
    }

    public ClientEngagement(UUID clientId, EngagementState state, Instant stateSince, Instant lastActivityAt,
            Instant lastSuccessfulContactAt, Instant lastAttemptAt, int failedAttemptsSinceDormant,
            Instant cooldownUntil, Instant computedAt) {
        this.clientId = clientId;
        this.state = state;
        this.stateSince = stateSince;
        this.lastActivityAt = lastActivityAt;
        this.lastSuccessfulContactAt = lastSuccessfulContactAt;
        this.lastAttemptAt = lastAttemptAt;
        this.failedAttemptsSinceDormant = failedAttemptsSinceDormant;
        this.cooldownUntil = cooldownUntil;
        this.computedAt = computedAt;
    }

    /** The first cached result for a client. {@code stateSince} is when the state was observed, never backdated. */
    public static ClientEngagement first(UUID clientId, EngagementResult result, Instant now) {
        return new ClientEngagement(clientId, result.state(), now, result.lastActivityAt(),
                result.lastSuccessfulContactAt(), result.lastAttemptAt(), result.failedAttemptsSinceDormant(),
                result.cooldownUntil(), now);
    }

    /** Replaces the cached values with a new result. {@code stateSince} moves only when the state changes. */
    public void update(EngagementResult result, Instant now) {
        if (result.state() != state) {
            state = result.state();
            stateSince = now;
        }
        lastActivityAt = result.lastActivityAt();
        lastSuccessfulContactAt = result.lastSuccessfulContactAt();
        lastAttemptAt = result.lastAttemptAt();
        failedAttemptsSinceDormant = result.failedAttemptsSinceDormant();
        cooldownUntil = result.cooldownUntil();
        computedAt = now;
    }

    /**
     * The cached values as a result, for code that needs the state without re-deriving it. The
     * reason fields are not cached, so they are null here.
     */
    public EngagementResult asResult() {
        return new EngagementResult(state, null, lastActivityAt, lastSuccessfulContactAt, lastAttemptAt,
                failedAttemptsSinceDormant, cooldownUntil, null, null);
    }

    public UUID getClientId() {
        return clientId;
    }

    public EngagementState getState() {
        return state;
    }

    public Instant getStateSince() {
        return stateSince;
    }

    public Instant getLastActivityAt() {
        return lastActivityAt;
    }

    public Instant getLastSuccessfulContactAt() {
        return lastSuccessfulContactAt;
    }

    public Instant getLastAttemptAt() {
        return lastAttemptAt;
    }

    public int getFailedAttemptsSinceDormant() {
        return failedAttemptsSinceDormant;
    }

    public Instant getCooldownUntil() {
        return cooldownUntil;
    }

    public Instant getComputedAt() {
        return computedAt;
    }

    public Long getRecordVersion() {
        return recordVersion;
    }
}

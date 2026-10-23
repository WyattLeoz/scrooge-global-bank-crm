package com.scrooge.crm.engagementoutreach.domain.client;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/** One channel the client must not be contacted on. BRANCH cannot be suppressed. */
@Entity
@Table(name = "channel_suppression")
public class ChannelSuppression {

    @EmbeddedId
    private Id id;

    private Instant createdAt;

    /** {@code null} means the suppression never expires. */
    private Instant expiresAt;

    protected ChannelSuppression() {
    }

    public ChannelSuppression(Id id, Instant createdAt, Instant expiresAt) {
        this.id = id;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public Id getId() {
        return id;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    @Embeddable
    public record Id(
            UUID clientId,
            @Enumerated(EnumType.STRING) Channel channel,
            @Enumerated(EnumType.STRING) SuppressionSource source) implements Serializable {
    }
}

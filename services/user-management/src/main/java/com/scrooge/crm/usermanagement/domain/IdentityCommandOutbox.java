package com.scrooge.crm.usermanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "identity_command_outbox")
public class IdentityCommandOutbox {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "command_type", nullable = false, updatable = false, length = 50)
    private String commandType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IdentityCommandStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Null until the provider command completes successfully. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** For JPA only. */
    protected IdentityCommandOutbox() {
    }
}

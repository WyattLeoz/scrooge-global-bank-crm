package com.scrooge.crm.clientmanagement.domain.client;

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

/** Sanitized result of comparing demo-only identity fields with a client profile. */
@Entity
@Table(name = "synthetic_identity_evidence")
public class SyntheticIdentityEvidence {

    public enum Outcome { MATCHED, MISMATCHED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "attempt_id", nullable = false, updatable = false)
    private Long attemptId;

    @Column(name = "evidence_id", nullable = false, updatable = false, unique = true)
    private UUID evidenceId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "profile_version", nullable = false, updatable = false)
    private long profileVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 16)
    private Outcome outcome;

    @Column(name = "reason_code", nullable = false, updatable = false, length = 40)
    private String reasonCode;

    @Column(name = "actor_id", nullable = false, updatable = false, length = 100)
    private String actorId;

    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    protected SyntheticIdentityEvidence() {
    }

    public SyntheticIdentityEvidence(String legalEntityId, UUID clientId, long profileVersion,
                                     Outcome outcome, String reasonCode, String actorId, Instant checkedAt) {
        this.evidenceId = UUID.randomUUID();
        this.legalEntityId = legalEntityId;
        this.clientId = clientId;
        this.profileVersion = profileVersion;
        this.outcome = outcome;
        this.reasonCode = reasonCode;
        this.actorId = actorId;
        this.checkedAt = checkedAt;
    }

    public UUID evidenceId() { return evidenceId; }
    public UUID clientId() { return clientId; }
    public long profileVersion() { return profileVersion; }
    public Outcome outcome() { return outcome; }
    public String reasonCode() { return reasonCode; }
    public Instant checkedAt() { return checkedAt; }
}

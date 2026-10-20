package com.scrooge.crm.clientmanagement.domain.client;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** Immutable, version-bound manual review metadata. */
@Entity
@Table(name = "verification_evidence_reference")
public class VerificationEvidenceReference {

    @Id
    @Column(name = "reference_id", nullable = false, updatable = false)
    private UUID referenceId;

    @Column(name = "legal_entity_id", nullable = false, updatable = false, length = 64)
    private String legalEntityId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "profile_version", nullable = false, updatable = false)
    private long profileVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_method", nullable = false, updatable = false, length = 32)
    private VerificationReviewCommand.ReviewMethod reviewMethod;

    @Column(name = "evidence_reference", nullable = false, updatable = false, length = 120)
    private String evidenceReference;

    protected VerificationEvidenceReference() {
    }

    public VerificationEvidenceReference(String legalEntityId, UUID clientId, VerificationReviewCommand command) {
        this.referenceId = UUID.randomUUID();
        this.legalEntityId = legalEntityId;
        this.clientId = clientId;
        this.profileVersion = command.profileVersion();
        this.reviewMethod = command.reviewMethod();
        this.evidenceReference = command.evidenceReference();
    }

    public UUID referenceId() { return referenceId; }

    public String legalEntityId() { return legalEntityId; }

    public UUID clientId() { return clientId; }

    public long profileVersion() { return profileVersion; }

    public VerificationReviewCommand.ReviewMethod reviewMethod() { return reviewMethod; }

    public String evidenceReference() { return evidenceReference; }
}

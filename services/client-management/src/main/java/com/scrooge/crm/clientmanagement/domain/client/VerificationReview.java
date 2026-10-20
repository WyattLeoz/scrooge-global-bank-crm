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

/** Immutable, version-bound manual review metadata. */
@Entity
@Table(name = "verification_review")
public class VerificationReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "review_sequence", nullable = false, updatable = false)
    private Long sequence;

    @Column(name = "review_id", nullable = false, updatable = false, unique = true)
    private UUID reviewId;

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

    @Enumerated(EnumType.STRING)
    @Column(name = "result", nullable = false, updatable = false, length = 16)
    private VerificationReviewCommand.Result result;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, updatable = false, length = 40)
    private VerificationReviewCommand.ReasonCode reasonCode;

    @Column(name = "identity_evidence_reviewed", nullable = false, updatable = false)
    private boolean identityEvidenceReviewed;

    @Column(name = "name_matches", nullable = false, updatable = false)
    private boolean nameMatches;

    @Column(name = "date_of_birth_matches", nullable = false, updatable = false)
    private boolean dateOfBirthMatches;

    @Column(name = "attested", nullable = false, updatable = false)
    private boolean attested;

    @Column(name = "reviewed_by", nullable = false, updatable = false, length = 100)
    private String reviewedBy;

    @Column(name = "reviewed_at", nullable = false, updatable = false)
    private Instant reviewedAt;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    protected VerificationReview() {
    }

    public VerificationReview(VerificationEvidenceReference reference, VerificationReviewCommand command,
                              String reviewedBy, Instant reviewedAt, UUID idempotencyKey) {
        this.reviewId = UUID.randomUUID();
        this.referenceId = reference.referenceId();
        this.legalEntityId = reference.legalEntityId();
        this.clientId = reference.clientId();
        this.profileVersion = command.profileVersion();
        this.reviewMethod = command.reviewMethod();
        this.evidenceReference = command.evidenceReference();
        this.result = command.result();
        this.reasonCode = command.reasonCode();
        this.identityEvidenceReviewed = command.identityEvidenceReviewed();
        this.nameMatches = command.nameMatches();
        this.dateOfBirthMatches = command.dateOfBirthMatches();
        this.attested = command.attested();
        this.reviewedBy = reviewedBy;
        this.reviewedAt = reviewedAt;
        this.idempotencyKey = idempotencyKey;
    }

    public VerificationReviewCommand command() {
        return new VerificationReviewCommand(profileVersion, reviewMethod, evidenceReference, result, reasonCode,
            identityEvidenceReviewed, nameMatches, dateOfBirthMatches, attested);
    }

    public boolean approvedAtSubmission() { return result == VerificationReviewCommand.Result.PASSED; }

    public Long sequence() { return sequence; }

    public UUID reviewId() { return reviewId; }

    public UUID referenceId() { return referenceId; }

    public String legalEntityId() { return legalEntityId; }

    public UUID clientId() { return clientId; }

    public long profileVersion() { return profileVersion; }

    public VerificationReviewCommand.ReviewMethod reviewMethod() { return reviewMethod; }

    public String evidenceReference() { return evidenceReference; }

    public VerificationReviewCommand.Result result() { return result; }

    public VerificationReviewCommand.ReasonCode reasonCode() { return reasonCode; }

    public boolean identityEvidenceReviewed() { return identityEvidenceReviewed; }

    public boolean nameMatches() { return nameMatches; }

    public boolean dateOfBirthMatches() { return dateOfBirthMatches; }

    public boolean attested() { return attested; }

    public String reviewedBy() { return reviewedBy; }

    public Instant reviewedAt() { return reviewedAt; }

    public UUID idempotencyKey() { return idempotencyKey; }
}

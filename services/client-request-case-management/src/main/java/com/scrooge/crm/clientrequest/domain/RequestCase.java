package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "request_case")
public class RequestCase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_number", nullable = false, updatable = false)
    private String caseNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RequestCategory category;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    @Column(name = "client_ref", nullable = false)
    private String clientRef;

    @Column(nullable = false, columnDefinition = "text")
    private String details;

    // Null for manually created cases; set when an external system submits the request.
    @Column(name = "external_request_id")
    private String externalRequestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CaseStatus status;

    // The agent's User Management id. Cases named the agent by Cognito subject until V12.
    @Column(name = "assigned_user_id", nullable = false)
    private UUID assignedUserId;

    // Who checks in after the case was completed, once the client has moved to another agent; null means the assigned agent.
    @Column(name = "check_in_user_id")
    private UUID checkInUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CaseSource source;

    // The fields below are null for manually created cases.
    @Column(name = "client_email")
    private String clientEmail;

    @Column
    private String subject;

    @Column(name = "source_thread_id")
    private String sourceThreadId;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "classified_by")
    private String classifiedBy;

    @Column(name = "classification_confidence")
    private BigDecimal classificationConfidence;

    @Column(name = "classification_reason")
    private String classificationReason;

    @Column(name = "category_needs_review", nullable = false)
    private boolean categoryNeedsReview;

    // When the client is owed an answer. Null only for a case the previous release opened during a rollout.
    @Column(name = "due_at")
    private Instant dueAt;

    // The case this one was merged into as a repeat; null for every case that was not.
    @Column(name = "merged_into_id")
    private UUID mergedIntoId;

    // When the client was erased and their data on the case blanked (V28). Written only by the erasure, never through here.
    @Column(name = "client_erased_at", insertable = false, updatable = false)
    private Instant clientErasedAt;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RequestCase() {
    }

    public static RequestCase open(
        String caseNumber,
        RequestCategory category,
        String clientName,
        String clientRef,
        String details,
        UUID assignedUserId,
        Instant now
    ) {
        RequestCase requestCase = new RequestCase();
        requestCase.caseNumber = caseNumber;
        requestCase.category = category;
        requestCase.clientName = clientName;
        requestCase.clientRef = clientRef;
        requestCase.details = details;
        requestCase.status = CaseStatus.NEW;
        requestCase.source = CaseSource.MANUAL;
        requestCase.assignedUserId = assignedUserId;
        requestCase.createdAt = now;
        requestCase.updatedAt = now;
        requestCase.dueAt = CaseDeadlines.dueAt(category, now);
        return requestCase;
    }

    /** A case opened from a client's email, already classified. */
    public static RequestCase fromEmail(
        String caseNumber,
        String clientName,
        String clientRef,
        String clientEmail,
        String subject,
        String details,
        String gmailMessageId,
        String threadId,
        Instant receivedAt,
        Classification classification,
        UUID assignedUserId,
        Instant now
    ) {
        RequestCase requestCase = open(caseNumber, classification.category(), clientName, clientRef, details, assignedUserId, now);
        requestCase.source = CaseSource.GMAIL;
        requestCase.externalRequestId = "gmail:" + gmailMessageId;
        requestCase.clientEmail = clientEmail;
        requestCase.subject = subject;
        requestCase.sourceThreadId = threadId;
        requestCase.receivedAt = receivedAt;
        requestCase.classifiedBy = classification.classifiedBy();
        requestCase.classificationConfidence = BigDecimal.valueOf(classification.confidence()).setScale(2, RoundingMode.HALF_UP);
        requestCase.classificationReason = classification.reason();
        requestCase.categoryNeedsReview = classification.needsReview();
        return requestCase;
    }

    /**
     * Whether the category changed. An agent's choice replaces the automatic one, and the case is due when the new
     * category says, counted from when it opened.
     */
    public boolean changeCategory(RequestCategory category, Instant now) {
        if (category == null || category == this.category) {
            return false;
        }
        this.category = category;
        this.dueAt = CaseDeadlines.dueAt(category, createdAt);
        this.classifiedBy = Classification.AGENT;
        this.classificationConfidence = null;
        this.classificationReason = null;
        this.categoryNeedsReview = false;
        this.updatedAt = now;
        return true;
    }

    /** The agent confirmed the automatic category is right. */
    public void confirmCategory(Instant now) {
        this.categoryNeedsReview = false;
        this.updatedAt = now;
    }

    public void touch(Instant now) {
        this.updatedAt = now;
    }

    /** The client now has another agent, so the case goes with them. */
    public void handOver(UUID userId, Instant now) {
        this.assignedUserId = userId;
        this.updatedAt = now;
    }

    /** The client moved after the case was completed: their new agent checks in, and the case stays with whoever completed it. */
    public void passCheckIn(UUID userId, Instant now) {
        this.checkInUserId = userId.equals(assignedUserId) ? null : userId;
        this.updatedAt = now;
    }

    public void edit(String clientName, String clientRef, String details, Instant now) {
        if (clientName != null) {
            this.clientName = clientName;
        }
        if (clientRef != null) {
            this.clientRef = clientRef;
        }
        if (details != null) {
            this.details = details;
        }
        this.updatedAt = now;
    }

    /** Whether the deadline changed. */
    public boolean changeDueAt(Instant dueAt, Instant now) {
        if (dueAt == null || dueAt.equals(this.dueAt)) {
            return false;
        }
        this.dueAt = dueAt;
        this.updatedAt = now;
        return true;
    }

    public void moveTo(CaseStatus target, Instant now) {
        this.status = target;
        this.updatedAt = now;
    }

    /** Closes this case as a repeat of {@code original}, which carries on. */
    public void mergeInto(RequestCase original, Instant now) {
        this.status = CaseStatus.REJECTED;
        this.mergedIntoId = original.id();
        this.updatedAt = now;
    }

    public UUID id() {
        return id;
    }

    public String caseNumber() {
        return caseNumber;
    }

    public RequestCategory category() {
        return category;
    }

    public String clientName() {
        return clientName;
    }

    public String clientRef() {
        return clientRef;
    }

    public String details() {
        return details;
    }

    public String externalRequestId() {
        return externalRequestId;
    }

    public CaseStatus status() {
        return status;
    }

    public UUID assignedUserId() {
        return assignedUserId;
    }

    /** Whether this is the case of the agent with this User Management id. */
    public boolean assignedTo(UUID userId) {
        return userId != null && userId.equals(assignedUserId);
    }

    /** Whether this agent is the one to check in with the client once the case is completed. */
    public boolean checksInWith(UUID userId) {
        return userId != null && userId.equals(checkInUserId == null ? assignedUserId : checkInUserId);
    }

    /**
     * Whether a reply can go back by email, in the client's own thread: only a case opened from a
     * client's email has one. A case entered by hand is answered outside the CRM.
     */
    public boolean repliesByEmail() {
        return source == CaseSource.GMAIL && clientEmail != null && !clientEmail.isBlank();
    }

    public CaseSource source() {
        return source;
    }

    public String clientEmail() {
        return clientEmail;
    }

    public String subject() {
        return subject;
    }

    public String sourceThreadId() {
        return sourceThreadId;
    }

    public Instant receivedAt() {
        return receivedAt;
    }

    public String classifiedBy() {
        return classifiedBy;
    }

    public Double classificationConfidence() {
        return classificationConfidence == null ? null : classificationConfidence.doubleValue();
    }

    public String classificationReason() {
        return classificationReason;
    }

    public boolean categoryNeedsReview() {
        return categoryNeedsReview;
    }

    public Instant dueAt() {
        return dueAt;
    }

    public UUID mergedIntoId() {
        return mergedIntoId;
    }

    /** Null unless the client was erased; the case then holds placeholders instead of their name, email and words. */
    public Instant clientErasedAt() {
        return clientErasedAt;
    }

    public Long version() {
        return version;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
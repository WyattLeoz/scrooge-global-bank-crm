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

    @Column(name = "assigned_agent_id", nullable = false)
    private String assignedAgentId;

    // The same agent's User Management id. Null until linked: see V9__case_assigned_user.sql.
    @Column(name = "assigned_user_id")
    private UUID assignedUserId;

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
        String assignedAgentId,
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
        requestCase.assignedAgentId = assignedAgentId;
        requestCase.createdAt = now;
        requestCase.updatedAt = now;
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
        String assignedAgentId,
        Instant now
    ) {
        RequestCase requestCase = open(caseNumber, classification.category(), clientName, clientRef, details, assignedAgentId, now);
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

    /** Whether the category changed. An agent's choice replaces the automatic one. */
    public boolean changeCategory(RequestCategory category, Instant now) {
        if (category == null || category == this.category) {
            return false;
        }
        this.category = category;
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

    public void moveTo(CaseStatus target, Instant now) {
        this.status = target;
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

    public String assignedAgentId() {
        return assignedAgentId;
    }

    public UUID assignedUserId() {
        return assignedUserId;
    }

    /**
     * Whether this is the agent's case: by User Management id once the case records it. By Cognito subject until then,
     * which is also all a caller without a User Management id (the local header sign-in) can match.
     */
    public boolean assignedTo(String agentId, UUID userId) {
        return assignedUserId != null ? assignedUserId.equals(userId) : assignedAgentId.equals(agentId);
    }

    /** Records the assigned agent's User Management id; the first one recorded stays. */
    public void linkAssignedUser(UUID userId) {
        if (assignedUserId == null) {
            assignedUserId = userId;
        }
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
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
        requestCase.assignedAgentId = assignedAgentId;
        requestCase.createdAt = now;
        requestCase.updatedAt = now;
        return requestCase;
    }

    public void edit(RequestCategory category, String clientName, String clientRef, String details, Instant now) {
        if (category != null) {
            this.category = category;
        }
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
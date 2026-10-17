package com.scrooge.crm.clientrequest.domain;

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

/** One line of a case's checklist. An agent decides whether it is met; nothing marks it automatically. */
@Entity
@Table(name = "case_requirement")
public class CaseRequirement {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private RequirementCode code;

    @Column(nullable = false, updatable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RequirementStatus status;

    // Null unless the agent matched an attachment to this requirement.
    @Column(name = "attachment_id")
    private UUID attachmentId;

    @Column
    private String note;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected CaseRequirement() {
    }

    public CaseRequirement(UUID caseId, RequirementCode code, int position) {
        this.caseId = caseId;
        this.code = code;
        this.position = position;
        this.status = RequirementStatus.PENDING;
    }

    public void update(RequirementStatus status, UUID attachmentId, String note, String agentId, Instant now) {
        this.status = status;
        this.attachmentId = status == RequirementStatus.RECEIVED ? attachmentId : null;
        this.note = note;
        this.updatedBy = agentId;
        this.updatedAt = now;
    }

    public UUID id() {
        return id;
    }

    public UUID caseId() {
        return caseId;
    }

    public RequirementCode code() {
        return code;
    }

    public int position() {
        return position;
    }

    public RequirementStatus status() {
        return status;
    }

    public UUID attachmentId() {
        return attachmentId;
    }

    public String note() {
        return note;
    }

    public String updatedBy() {
        return updatedBy;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}

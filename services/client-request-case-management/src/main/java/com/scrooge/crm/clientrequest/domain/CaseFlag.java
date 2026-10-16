package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A private marker an agent puts on a case for their own follow-up. Never a workflow status. */
@Entity
@Table(name = "case_flag")
public class CaseFlag {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CaseFlag() {
    }

    public CaseFlag(UUID caseId, String agentId, Instant createdAt) {
        this.caseId = caseId;
        this.agentId = agentId;
        this.createdAt = createdAt;
    }

    public UUID caseId() {
        return caseId;
    }

    public String agentId() {
        return agentId;
    }
}
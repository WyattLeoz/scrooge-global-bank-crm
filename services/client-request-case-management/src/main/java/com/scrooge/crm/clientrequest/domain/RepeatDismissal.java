package com.scrooge.crm.clientrequest.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An agent said a case is not a repeat of another case, so that one is not suggested again. */
@Entity
@Table(name = "case_repeat_dismissal")
public class RepeatDismissal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "case_id", nullable = false, updatable = false)
    private UUID caseId;

    @Column(name = "other_case_id", nullable = false, updatable = false)
    private UUID otherCaseId;

    @Column(name = "dismissed_by", nullable = false, updatable = false)
    private String dismissedBy;

    @Column(name = "dismissed_at", nullable = false, updatable = false)
    private Instant dismissedAt;

    protected RepeatDismissal() {
    }

    public RepeatDismissal(UUID caseId, UUID otherCaseId, String dismissedBy, Instant dismissedAt) {
        this.caseId = caseId;
        this.otherCaseId = otherCaseId;
        this.dismissedBy = dismissedBy;
        this.dismissedAt = dismissedAt;
    }

    public UUID otherCaseId() {
        return otherCaseId;
    }
}

package com.scrooge.crm.engagementoutreach.domain.attempt;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The stored response of one logged attempt, for idempotent replays. Written once, never updated. */
@Entity
@Table(name = "attempt_log_response")
public class AttemptLogResponse {

    @Id
    private UUID attemptId;

    @JdbcTypeCode(SqlTypes.JSON)
    private LogAttemptResult response;

    private Instant createdAt;

    protected AttemptLogResponse() {
    }

    public AttemptLogResponse(UUID attemptId, LogAttemptResult response, Instant createdAt) {
        this.attemptId = attemptId;
        this.response = response;
        this.createdAt = createdAt;
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public LogAttemptResult getResponse() {
        return response;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.attempt.LogAttemptResult;

/** {@code 201} (or {@code 200} on an idempotent replay): the attempt, a toast line and what it changed. */
public record LogAttemptResponse(AttemptResponse attempt, String summary, LogAttemptResult.Effects effects) {

    public static LogAttemptResponse from(LogAttemptResult result) {
        return new LogAttemptResponse(AttemptResponse.from(result.attempt()), result.summary(), result.effects());
    }
}

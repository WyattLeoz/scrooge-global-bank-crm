package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.attempt.LogAttemptResult;

/** {@code 201} (or {@code 200} on an idempotent replay): the attempt, what it changed, and a toast line. */
public record LogAttemptResponse(AttemptResponse attempt, LogAttemptResult.Effects effects, String summary) {

    public static LogAttemptResponse from(LogAttemptResult result) {
        return new LogAttemptResponse(AttemptResponse.from(result.attempt()), result.effects(), result.summary());
    }
}

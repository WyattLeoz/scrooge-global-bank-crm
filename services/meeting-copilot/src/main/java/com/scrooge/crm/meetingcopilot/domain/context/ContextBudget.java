package com.scrooge.crm.meetingcopilot.domain.context;

import java.time.Duration;
import java.util.Objects;

/**
 * The size limits {@link ContextSelectionPolicy} enforces (invariant 4): how
 * far around the meeting to look, and how much selected content the model
 * may receive. Bound to {@code crm.copilot.*} - see
 * {@code infrastructure/config/CopilotProperties}.
 */
public record ContextBudget(Duration lookback, Duration lookahead, int maxItems, int maxCharacters) {

    public ContextBudget {
        Objects.requireNonNull(lookback, "lookback");
        Objects.requireNonNull(lookahead, "lookahead");
        if (lookback.isNegative()) {
            throw new IllegalArgumentException("lookback must not be negative");
        }
        if (lookahead.isNegative()) {
            throw new IllegalArgumentException("lookahead must not be negative");
        }
        if (maxItems < 1) {
            throw new IllegalArgumentException("maxItems must be at least 1");
        }
        if (maxCharacters < 1) {
            throw new IllegalArgumentException("maxCharacters must be at least 1");
        }
    }
}

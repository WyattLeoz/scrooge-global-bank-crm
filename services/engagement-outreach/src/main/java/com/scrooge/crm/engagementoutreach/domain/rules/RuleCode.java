package com.scrooge.crm.engagementoutreach.domain.rules;

/** Contact rules. Stored in {@code rule_override_codes} when a soft rule is acknowledged. */
public enum RuleCode {
    /** Hard: the client is closed to outreach. */
    CLOSED,
    CALLBACK_PENDING,
    COOLDOWN,
    ROLLING_LIMIT,
    DAILY_LIMIT
}

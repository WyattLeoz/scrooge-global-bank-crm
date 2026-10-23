package com.scrooge.crm.engagementoutreach.domain.rules;

/** Contact rules (spec §7, §9). Stored in {@code rule_override_codes} when a soft rule is acknowledged. */
public enum RuleCode {
    CLIENT_NOT_ACTIVE,
    CLOSED,
    UNREACHABLE,
    ALL_CHANNELS_SUPPRESSED,
    CHANNEL_SUPPRESSED,
    CRITERIA_NOT_MET,
    ALREADY_CONVERTED,
    DECLINED,
    CAMPAIGN_CAP,
    CALLBACK_PENDING,
    COOLDOWN,
    ROLLING_LIMIT,
    DAILY_LIMIT
}

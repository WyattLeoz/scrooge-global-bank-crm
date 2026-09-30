package com.scrooge.crm.meetingcopilot.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.*} - the {@code ContextBudget} values
 * that bound the context invariant 4 requires. Constructor-bound, per
 * AGENTS.md; never {@code @Value} on a field.
 */
@ConfigurationProperties("crm.copilot")
public record CopilotProperties(Duration relevanceLookback, Duration relevanceLookahead, int maxItems, int maxCharacters) {
}

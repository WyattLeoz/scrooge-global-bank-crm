package com.scrooge.crm.engagementoutreach.infrastructure.config;

import com.scrooge.crm.engagementoutreach.domain.attempt.LoggingSettings;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Every tunable business number, bound from {@code crm.outreach} and validated at startup. The
 * values live in application.yml, not in code, so changing a threshold is a configuration
 * change (QA-M2). The nested types are domain records, so the pure rule classes take them
 * without depending on Spring.
 */
@Validated
@ConfigurationProperties("crm.outreach")
public record OutreachProperties(
        @NotNull @Valid RuleSettings rules,
        @NotNull @Valid LoggingSettings logging,
        @NotNull @Valid ScoringSettings scoring,
        @NotNull ZoneId zone) {
}

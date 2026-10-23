package com.scrooge.crm.engagementoutreach.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.campaign.ScoringSettings;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleSettings;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Binds the real application.yml: the shipped values are the spec's, and an out-of-range or
 * inconsistent value stops startup (QA-M2).
 */
class OutreachPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Binding.class);

    @Test
    void shippedValuesMatchTheSpec() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            OutreachProperties properties = context.getBean(OutreachProperties.class);

            assertThat(properties.zone()).isEqualTo(ZoneId.of("Asia/Singapore"));
            assertThat(properties.rules()).isEqualTo(new RuleSettings(6, 12, 3, 30, 4, 30, 1));
            assertThat(properties.logging().maxBackdateDays()).isEqualTo(30);
            assertThat(properties.logging().backdatedLimitSkipHours()).isEqualTo(24);
            ScoringSettings scoring = properties.scoring();
            assertThat(scoring.base()).isEqualTo(40);
            assertThat(scoring.recentInterest().points()).isEqualTo(25);
            assertThat(scoring.campaignFatigue().pointsPerAttempt()).isEqualTo(-8);
            assertThat(scoring.atRisk().highValueDepositSgd()).isEqualTo(50_000);
            assertThat(scoring.tierFor(70)).isEqualTo(PriorityTier.HIGH);
            assertThat(scoring.tierFor(44)).isEqualTo(PriorityTier.LOW);
        });
    }

    /** Each bad value must fail on its own field, not on something unrelated. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "crm.outreach.rules.quiet-after-months=0                          | rules.quietAfterMonths",
            "crm.outreach.rules.daily-limit=11                                | rules.dailyLimit",
            "crm.outreach.rules.dormant-after-months=6                        | rules.dormantAfterQuiet",
            "crm.outreach.logging.max-backdate-days=-1                        | logging.maxBackdateDays",
            "crm.outreach.scoring.base=101                                    | scoring.base",
            "crm.outreach.scoring.campaign-fatigue.points-per-attempt=8       | scoring.campaignFatigue.pointsPerAttempt",
            "crm.outreach.scoring.tiers.medium-from=70                        | scoring.tiers.ordered",
            "crm.outreach.scoring.responsiveness.unresponsive-rate-percent=60 | scoring.responsiveness.ratesOrdered",
            "crm.outreach.zone=Not/AZone                                      | crm.outreach.zone",
    })
    void badValueStopsStartup(String property, String failingField) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed()
                .getFailure().hasStackTraceContaining(failingField));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OutreachProperties.class)
    static class Binding {
    }
}

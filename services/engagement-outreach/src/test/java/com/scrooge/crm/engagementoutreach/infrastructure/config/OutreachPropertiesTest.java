package com.scrooge.crm.engagementoutreach.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Binds the real application.yml: the shipped values are the documented ones, and an
 * out-of-range value stops startup.
 */
class OutreachPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Binding.class);

    @Test
    void shippedValuesAreTheDocumentedOnes() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            OutreachProperties properties = context.getBean(OutreachProperties.class);

            assertThat(properties.zone()).isEqualTo(ZoneId.of("Asia/Singapore"));
            assertThat(properties.rules()).isEqualTo(new RuleSettings(30, 4, 30, 1));
            assertThat(properties.logging().maxBackdateDays()).isEqualTo(30);
            assertThat(properties.logging().backdatedLimitSkipHours()).isEqualTo(24);
        });
    }

    /** Each bad value must fail on its own field, not on something unrelated. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "crm.outreach.rules.not-interested-cooldown-days=366 | rules.notInterestedCooldownDays",
            "crm.outreach.rules.rolling-limit=0                  | rules.rollingLimit",
            "crm.outreach.rules.daily-limit=11                   | rules.dailyLimit",
            "crm.outreach.logging.max-backdate-days=-1           | logging.maxBackdateDays",
            "crm.outreach.zone=Not/AZone                         | crm.outreach.zone",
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

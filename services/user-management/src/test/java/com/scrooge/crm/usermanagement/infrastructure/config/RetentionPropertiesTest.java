package com.scrooge.crm.usermanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class RetentionPropertiesTest {

    @Test
    void acceptsTheConfirmedNoExpiryAndThirtyDayOperationalLogPolicy() {
        RetentionProperties properties = new RetentionProperties(false, 30);

        assertThat(properties.projectRecordExpiryEnabled()).isFalse();
        assertThat(properties.operationalLogRetentionDays()).isEqualTo(30);
    }

    @Test
    void rejectsAutomaticProjectRecordExpiry() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RetentionProperties(true, 30))
                .withMessageContaining("project-record-expiry-enabled");
    }

    @Test
    void rejectsAnyOperationalLogPeriodOtherThanThirtyDays() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RetentionProperties(false, 29))
                .withMessageContaining("operational-log-retention-days");
    }
}

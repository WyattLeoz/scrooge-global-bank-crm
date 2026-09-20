package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** In-memory delivery and code boundaries for PostgreSQL workflow tests; no AWS call is made. */
@TestConfiguration(proxyBeanMethods = false)
class EmailChangeTestConfiguration {

    @Bean
    @Primary
    VerificationSecretPort fakeVerificationSecret() {
        return () -> "integration-test-verification-secret".getBytes(StandardCharsets.UTF_8);
    }

    @Bean
    @Primary
    RecordingNotificationPort fakeNotificationPort() {
        return new RecordingNotificationPort();
    }

    static final class RecordingNotificationPort implements NotificationPort {
        private final List<String> codeRecipients = new ArrayList<>();
        private final List<String> changedRecipients = new ArrayList<>();

        @Override
        public NotificationResult sendEmailChangeCode(String address, String code, Instant expiresAt) {
            codeRecipients.add(address);
            return NotificationResult.delivered();
        }

        @Override
        public NotificationResult sendEmailChangedNotice(String address, Instant changedAt) {
            changedRecipients.add(address);
            return NotificationResult.delivered();
        }

        List<String> codeRecipients() { return List.copyOf(codeRecipients); }
        List<String> changedRecipients() { return List.copyOf(changedRecipients); }
    }
}

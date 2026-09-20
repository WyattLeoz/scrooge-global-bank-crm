package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.notification.NotificationClaimService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.domain.notification.NotificationKey;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutcome;
import com.scrooge.crm.usermanagement.domain.notification.NotificationPort;
import com.scrooge.crm.usermanagement.domain.notification.NotificationResult;
import com.scrooge.crm.usermanagement.domain.notification.NotificationStatus;
import com.scrooge.crm.usermanagement.domain.notification.NotificationType;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailChangeCodesTest {

    private static final UUID REQUEST_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant EXPIRES_AT = Instant.parse("2026-09-15T12:30:00.123456Z");
    private final EmailChangeCodes codes = new EmailChangeCodes(
            () -> "test-only-verification-secret".getBytes(StandardCharsets.UTF_8));

    @Test
    void aCodeIsDeterministicEightDigitsAndBoundToItsIssueExpiry() {
        String first = codes.codeFor(REQUEST_ID, EXPIRES_AT);

        assertThat(first).matches("\\d{8}");
        assertThat(codes.codeFor(REQUEST_ID, EXPIRES_AT)).isEqualTo(first);
        assertThat(codes.codeFor(REQUEST_ID, EXPIRES_AT.plusSeconds(1))).isNotEqualTo(first);
    }

    @Test
    void onlyTheIssuedCodeMatchesItsStoredVerificationHash() {
        String code = codes.codeFor(REQUEST_ID, EXPIRES_AT);
        byte[] hash = codes.verificationHash(REQUEST_ID, code);

        assertThat(codes.matches(REQUEST_ID, code, hash)).isTrue();
        assertThat(codes.matches(REQUEST_ID, "00000000", hash)).isFalse();
    }
}

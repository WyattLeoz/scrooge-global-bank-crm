package com.scrooge.crm.clientmanagement.domain.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClientVerificationTokenTest {

    @Test
    @DisplayName("hashToken produces consistent lowercase 64-char SHA-256 hex string")
    void hashTokenProducesSha256Hex() throws Exception {
        String rawToken = "sample-secret-token-12345";
        String expectedHash = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8))
        );

        String actualHash = ClientVerificationToken.hashToken(rawToken);

        assertThat(actualHash).isEqualTo(expectedHash);
        assertThat(actualHash).hasSize(64);
        assertThat(actualHash).matches("^[0-9a-f]{64}$");

        assertThatThrownBy(() -> ClientVerificationToken.hashToken(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("rawToken must not be null");
    }

    @Test
    @DisplayName("isExpired correctly evaluates 48-hour expiration lifecycle")
    void expirationLifecycleEvaluation() {
        Instant now = Instant.parse("2026-10-27T10:00:00Z");
        Instant expiresAt = now.plus(48, ChronoUnit.HOURS);
        UUID clientId = UUID.randomUUID();
        String tokenHash = ClientVerificationToken.hashToken("raw-token");

        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(),
            clientId,
            tokenHash,
            expiresAt,
            now
        );

        // Before expiration
        assertThat(token.isExpired(now)).isFalse();
        assertThat(token.isExpired(now.plus(24, ChronoUnit.HOURS))).isFalse();
        assertThat(token.isExpired(expiresAt.minusSeconds(1))).isFalse();

        // At or after expiration
        assertThat(token.isExpired(expiresAt)).isTrue();
        assertThat(token.isExpired(expiresAt.plusSeconds(1))).isTrue();
        assertThat(token.isExpired(expiresAt.plus(1, ChronoUnit.DAYS))).isTrue();
    }

    @Test
    @DisplayName("isUsable returns true only when unexpired and unused")
    void usabilityLifecycle() {
        Instant createdAt = Instant.parse("2026-10-27T10:00:00Z");
        Instant expiresAt = createdAt.plus(48, ChronoUnit.HOURS);
        UUID clientId = UUID.randomUUID();
        String tokenHash = ClientVerificationToken.hashToken("test-token");

        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(),
            clientId,
            tokenHash,
            expiresAt,
            createdAt
        );

        Instant probeTime = createdAt.plus(24, ChronoUnit.HOURS);
        assertThat(token.isUsable(probeTime)).isTrue();

        // Expired -> unusable
        Instant expiredProbeTime = expiresAt.plusSeconds(1);
        assertThat(token.isUsable(expiredProbeTime)).isFalse();

        // Mark used within validity window -> unusable
        token.markUsed(probeTime);
        assertThat(token.getUsedAt()).isEqualTo(probeTime);
        assertThat(token.usedAt()).isEqualTo(probeTime);
        assertThat(token.isUsable(probeTime)).isFalse();
    }

    @Test
    @DisplayName("markUsed records usage timestamp")
    void markUsedRecordsTimestamp() {
        Instant createdAt = Instant.parse("2026-10-27T10:00:00Z");
        Instant expiresAt = createdAt.plus(48, ChronoUnit.HOURS);
        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "hash123",
            expiresAt,
            createdAt
        );

        assertThat(token.getUsedAt()).isNull();

        Instant usedAt = createdAt.plus(1, ChronoUnit.HOURS);
        token.markUsed(usedAt);

        assertThat(token.getUsedAt()).isEqualTo(usedAt);

        assertThatThrownBy(() -> token.markUsed(null))
            .isInstanceOf(NullPointerException.class);
    }
}

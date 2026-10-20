package com.scrooge.crm.clientmanagement.domain.notification;

import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailEventTest {

    @Test
    void equivalentRecipientFingerprintsAreDeduplicated() {
        String fingerprint = "a".repeat(64);
        EmailEvent event = new EmailEvent(
            UUID.randomUUID(),
            "client-created:entity-sg:123",
            "correlation-1",
            "entity-sg",
            "agent-1",
            UUID.randomUUID(),
            EmailEventType.CLIENT_CREATED,
            Instant.parse("2026-09-15T00:00:00Z"),
            List.of(recipient(fingerprint), recipient(fingerprint))
        );

        assertThat(event.recipients()).hasSize(1);
    }

    private EmailRecipient recipient(String fingerprint) {
        return new EmailRecipient(
            UUID.randomUUID(),
            fingerprint,
            new EncryptedPayload("test-key", new byte[]{1, 2, 3})
        );
    }
}

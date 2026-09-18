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

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailChangeRequestTest {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");

    @Test
    void aPendingRequestCanBeReissuedWithANewExpiryAndHash() {
        EmailChangeRequest request = EmailChangeRequest.pending(
                USER_ID, ACTOR_ID, "New.Address@bank.com", new byte[] {1}, NOW.plusSeconds(1800), NOW);

        request.reissue(new byte[] {2}, NOW.plusSeconds(3600), NOW.plusSeconds(1));

        assertThat(request.status()).isEqualTo(EmailChangeStatus.PENDING);
        assertThat(request.proposedEmailNormalized()).isEqualTo("new.address@bank.com");
        assertThat(request.verificationCodeHash()).containsExactly((byte) 2);
        assertThat(request.expiresAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(request.updatedAt()).isEqualTo(NOW.plusSeconds(1));
    }
}

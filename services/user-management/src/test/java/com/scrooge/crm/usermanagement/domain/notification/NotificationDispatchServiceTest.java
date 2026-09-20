package com.scrooge.crm.usermanagement.domain.notification;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeCodes;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationDispatchServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");

    @Test
    void aQueuedCodeFromBeforeAReissueIsSupersededRatherThanDelivered() {
        NotificationClaimService claims = mock(NotificationClaimService.class);
        EmailChangeRequestRepository requests = mock(EmailChangeRequestRepository.class);
        NotificationPort notifier = mock(NotificationPort.class);
        UUID requestId = UUID.randomUUID();
        Instant oldExpiry = NOW.plusSeconds(60);
        EmailChangeRequest request = EmailChangeRequest.pending(requestId, UUID.randomUUID(), UUID.randomUUID(),
                "new@bank.com", new byte[] {1}, oldExpiry, NOW);
        NotificationOutbox oldNotification = NotificationOutbox.pending(NotificationType.EMAIL_CHANGE_CODE, requestId,
                NotificationKey.codeFor(requestId, oldExpiry), NOW);
        request.reissue(new byte[] {2}, NOW.plusSeconds(1800), NOW.plusSeconds(1));
        when(claims.claimBatch(any())).thenReturn(List.of(oldNotification));
        when(requests.findById(requestId)).thenReturn(Optional.of(request));

        new NotificationDispatchService(claims, requests,
                new EmailChangeCodes(() -> "test-secret".getBytes(StandardCharsets.UTF_8)), notifier,
                Clock.fixed(NOW.plusSeconds(2), ZoneOffset.UTC)).dispatchBatch();

        verify(claims).supersede(eq(oldNotification.id()), any(), eq("REQUEST_CODE_REPLACED"));
        verifyNoInteractions(notifier);
    }
}

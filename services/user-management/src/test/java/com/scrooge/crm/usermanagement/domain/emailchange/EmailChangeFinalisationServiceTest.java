package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.notification.NotificationOutbox;
import com.scrooge.crm.usermanagement.domain.notification.NotificationOutboxRepository;

import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EmailChangeFinalisationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T12:00:00Z");
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final EmailChangeRequestRepository requests = mock(EmailChangeRequestRepository.class);
    private final CrmEmailReservationRepository reservations = mock(CrmEmailReservationRepository.class);
    private final NotificationOutboxRepository notifications = mock(NotificationOutboxRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final EmailChangeFinalisationService service = new EmailChangeFinalisationService(users, requests, reservations,
            notifications, audit, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aProviderSuccessChangesTheLoginRetainsBothAddressesAndQueuesFormerAddressNotice() {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "old@bank.com", Role.AGENT, NOW.minusSeconds(3600));
        user.activate("sub-" + id, NOW.minusSeconds(1800));
        UUID requestId = UUID.randomUUID();
        EmailChangeRequest request = EmailChangeRequest.pending(requestId, id, id, "new@bank.com", new byte[] {1},
                NOW.plusSeconds(60), NOW.minusSeconds(1));
        request.beginApplying(NOW);
        user.beginCredentialTransition(requestId, CredentialTransitionType.EMAIL_CHANGE, NOW);
        CrmEmailReservation reservation = CrmEmailReservation.pending("new@bank.com", id, requestId, NOW.minusSeconds(1));
        when(users.findAllByIdForUpdate(List.of(id))).thenReturn(List.of(user));
        when(requests.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
        when(reservations.findByPendingRequestIdForUpdate(requestId)).thenReturn(Optional.of(reservation));
        when(notifications.findByIdempotencyKey(any())).thenReturn(Optional.empty());

        assertThat(service.succeed(id)).isTrue();

        assertThat(user.email()).isEqualTo("new@bank.com");
        assertThat(user.credentialTransitionId()).isNull();
        assertThat(request.status()).isEqualTo(EmailChangeStatus.COMPLETED);
        assertThat(request.previousEmail()).isEqualTo("old@bank.com");
        assertThat(reservation.pendingRequestId()).isNull();
        verify(notifications).saveAndFlush(any(NotificationOutbox.class));
        verify(audit).append(any(), any(), any(), any(), any(), any(), any());
    }
}

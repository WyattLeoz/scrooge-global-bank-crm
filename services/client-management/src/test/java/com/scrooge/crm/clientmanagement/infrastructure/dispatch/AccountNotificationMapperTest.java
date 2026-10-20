package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.infrastructure.config.AccountNotificationProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;

/**
 * Proves account notification intent is consolidated onto the existing email outbox without
 * duplicating delivery, and that an unresolvable recipient retains the intent rather than dropping
 * it.
 */
class AccountNotificationMapperTest {

    private static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");
    private static final String LEGAL_ENTITY = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final AccountNotificationOutboxRepository accountNotifications =
        mock(AccountNotificationOutboxRepository.class);
    private final ClientRepository clients = mock(ClientRepository.class);
    private final NotificationOutboxPort emailNotifications = mock(NotificationOutboxPort.class);
    private final PayloadEncryptionPort encryption = mock(PayloadEncryptionPort.class);

    private final AccountNotificationMapper mapper = new AccountNotificationMapper(
        accountNotifications,
        clients,
        emailNotifications,
        encryption,
        new AccountNotificationProperties(50, Duration.ofSeconds(30)),
        Clock.fixed(NOW, ZoneOffset.UTC),
        new SimpleMeterRegistry()
    );

    @Test
    void mapsPendingAccountNotificationOntoTheEmailOutboxAsDelivered() {
        AccountNotificationOutbox notification = notification(AccountNotificationEventType.ACCOUNT_CREATED);
        when(accountNotifications.findByDeliveryStateAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
            AccountNotificationDeliveryState.PENDING, NOW, PageRequest.of(0, 50)))
            .thenReturn(List.of(notification));
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(client()));
        when(encryption.encrypt("jane.tan@example.com"))
            .thenReturn(new EncryptedPayload("alias/test", new byte[] {1, 2, 3}));

        int mapped = mapper.mapPendingAccountNotifications();

        assertThat(mapped).isEqualTo(1);
        ArgumentCaptor<EmailEvent> captor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(emailNotifications).append(captor.capture());
        EmailEvent emailEvent = captor.getValue();
        assertThat(emailEvent.eventType()).isEqualTo(EmailEventType.ACCOUNT_CREATED);
        assertThat(emailEvent.clientId()).isEqualTo(CLIENT_ID);
        assertThat(emailEvent.legalEntityId()).isEqualTo(LEGAL_ENTITY);
        assertThat(emailEvent.recipients()).hasSize(1);
        EmailRecipient recipient = emailEvent.recipients().getFirst();
        assertThat(recipient.addressFingerprint()).matches("[0-9a-f]{64}");
        assertThat(notification.deliveryState()).isEqualTo(AccountNotificationDeliveryState.DELIVERED);
        verify(accountNotifications).save(notification);
    }

    @Test
    void unmappableNotificationIsRetainedPendingAndNotDelivered() {
        AccountNotificationOutbox notification = notification(AccountNotificationEventType.ACCOUNT_DELETED);
        when(accountNotifications.findByDeliveryStateAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
            AccountNotificationDeliveryState.PENDING, NOW, PageRequest.of(0, 50)))
            .thenReturn(List.of(notification));
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());

        int mapped = mapper.mapPendingAccountNotifications();

        assertThat(mapped).isZero();
        verify(emailNotifications, never()).append(any());
        assertThat(notification.deliveryState()).isEqualTo(AccountNotificationDeliveryState.PENDING);
        assertThat(notification.attemptCount()).isEqualTo(1);
        assertThat(notification.availableAt()).isEqualTo(NOW.plusSeconds(30));
    }

    private static AccountNotificationOutbox notification(AccountNotificationEventType type) {
        return new AccountNotificationOutbox(type, CLIENT_ID, ACCOUNT_ID, "op-1", "corr-1", NOW);
    }

    private static Client client() {
        return Client.create(
            new ClientId(CLIENT_ID),
            LEGAL_ENTITY,
            "agent-1",
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationDeliveryState;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationEventType;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.AccountNotificationOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailFingerprint;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.config.AccountNotificationProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consolidates account notification intent onto the existing email outbox. The intent is written
 * atomically with the account mutation and is deduplicated by its recorded operation key, so an
 * already-mapped intent is never delivered twice.
 */
@Service
public class AccountNotificationMapper {

    private static final Logger log = LoggerFactory.getLogger(AccountNotificationMapper.class);

    private final AccountNotificationOutboxRepository accountNotifications;
    private final ClientRepository clients;
    private final NotificationOutboxPort emailNotifications;
    private final PayloadEncryptionPort encryption;
    private final AccountNotificationProperties properties;
    private final Clock clock;
    private final Counter mappedCounter;
    private final Counter failureCounter;

    public AccountNotificationMapper(
        AccountNotificationOutboxRepository accountNotifications,
        ClientRepository clients,
        NotificationOutboxPort emailNotifications,
        PayloadEncryptionPort encryption,
        AccountNotificationProperties properties,
        Clock clock,
        MeterRegistry meterRegistry
    ) {
        this.accountNotifications = accountNotifications;
        this.clients = clients;
        this.emailNotifications = emailNotifications;
        this.encryption = encryption;
        this.properties = properties;
        this.clock = clock;
        this.mappedCounter = meterRegistry.counter("crm.account.notification.mapped");
        this.failureCounter = meterRegistry.counter("crm.account.notification.failure");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int mapPendingAccountNotifications() {
        Instant now = clock.instant();
        List<AccountNotificationOutbox> pending = accountNotifications
            .findByDeliveryStateAndAvailableAtLessThanEqualOrderByOccurredAtAsc(
                AccountNotificationDeliveryState.PENDING,
                now,
                PageRequest.of(0, properties.batchSize())
            );
        int mapped = 0;
        for (AccountNotificationOutbox notification : pending) {
            if (mapNotification(notification, now)) {
                mapped++;
            }
        }
        return mapped;
    }

    private boolean mapNotification(AccountNotificationOutbox notification, Instant now) {
        Optional<Client> client = clients.findByClientId(notification.clientId());
        if (client.isEmpty()) {
            // The owning client is not visible in this deployment; retain the intent for a later
            // attempt rather than dropping it.
            notification.retry(now.plus(properties.retryBackoff()));
            accountNotifications.save(notification);
            failureCounter.increment();
            log.warn("Account notification {} has no resolvable client {}", notification.eventId(), notification.clientId());
            return false;
        }
        Client owningClient = client.get();
        String address = owningClient.emailNormalized();
        EmailEvent emailEvent = new EmailEvent(
            UUID.randomUUID(),
            "account-notification:" + notification.eventId(),
            notification.correlationId(),
            owningClient.legalEntityId(),
            notification.operationId(),
            notification.clientId(),
            toEmailEventType(notification.eventType()),
            now,
            List.of(new EmailRecipient(
                UUID.randomUUID(),
                EmailFingerprint.sha256Hex(address),
                encryption.encrypt(address)
            ))
        );
        emailNotifications.append(emailEvent);
        notification.delivered(now);
        accountNotifications.save(notification);
        mappedCounter.increment();
        log.debug("Mapped account notification {} onto the email outbox", notification.eventId());
        return true;
    }

    private static EmailEventType toEmailEventType(AccountNotificationEventType type) {
        return switch (type) {
            case ACCOUNT_CREATED -> EmailEventType.ACCOUNT_CREATED;
            case ACCOUNT_DELETED -> EmailEventType.ACCOUNT_DELETED;
        };
    }
}

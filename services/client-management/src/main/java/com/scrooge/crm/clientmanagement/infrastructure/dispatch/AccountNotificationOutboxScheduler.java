package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Maps retained account notification intent onto the existing email outbox. Enabled by default
 * through its own flag, independent of account audit delivery.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "crm.client.account-notification.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
public class AccountNotificationOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(AccountNotificationOutboxScheduler.class);

    private final AccountNotificationMapper mapper;

    public AccountNotificationOutboxScheduler(AccountNotificationMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(fixedDelayString = "${crm.client.account-notification.dispatcher.interval-ms:5000}")
    public void run() {
        try {
            int mapped = mapper.mapPendingAccountNotifications();
            if (mapped > 0) {
                log.debug("Account notification scheduler mapped {} intents", mapped);
            }
        } catch (Exception failure) {
            log.error("Error in scheduled account notification mapper run: {}", failure.getMessage(), failure);
        }
    }
}

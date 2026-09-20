package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.notification")
public record NotificationProperties(String senderAddress, String region) {
    public NotificationProperties {
        if (senderAddress == null || senderAddress.isBlank() || region == null || region.isBlank()) {
            throw new IllegalArgumentException("crm.notification.sender-address and crm.notification.region must be set");
        }
    }
}

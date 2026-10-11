package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.crm.*} - where the CRM services this
 * module reads from live. Plain base URLs (no credentials: the Agent's own
 * bearer token is forwarded per request), so pointing a deployment at a
 * different environment is a configuration change only.
 */
@ConfigurationProperties("crm.copilot.crm")
public record CrmProperties(String clientManagementBaseUrl, String accountManagementBaseUrl) {

    public CrmProperties {
        requireText(clientManagementBaseUrl, "crm.copilot.crm.client-management-base-url");
        requireText(accountManagementBaseUrl, "crm.copilot.crm.account-management-base-url");
    }

    private static void requireText(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(key + " must be set");
        }
    }
}

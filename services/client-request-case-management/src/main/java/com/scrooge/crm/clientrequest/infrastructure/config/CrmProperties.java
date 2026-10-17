package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code crm.client-request.crm.*}: where Client Management lives. The agent's own token is forwarded. */
@ConfigurationProperties("crm.client-request.crm")
public record CrmProperties(String clientManagementBaseUrl) {

    public CrmProperties {
        clientManagementBaseUrl = clientManagementBaseUrl == null || clientManagementBaseUrl.isBlank()
            ? "http://localhost:8082" : clientManagementBaseUrl.strip();
    }
}

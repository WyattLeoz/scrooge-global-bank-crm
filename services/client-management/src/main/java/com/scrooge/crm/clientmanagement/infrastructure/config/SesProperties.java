package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "crm.ses")
public record SesProperties(
    String region,
    String endpointUrl,
    String fromAddress,
    int maxDeliveryAttempts,
    long backoffBaseMs,
    int batchSize
) {

    public SesProperties {
        if (region == null || region.isBlank()) {
            region = "ap-southeast-1";
        }
        if (fromAddress == null || fromAddress.isBlank()) {
            fromAddress = "no-reply@scrooge.example";
        }
        if (maxDeliveryAttempts <= 0) {
            maxDeliveryAttempts = 3;
        }
        if (backoffBaseMs <= 0) {
            backoffBaseMs = 1000;
        }
        if (batchSize <= 0) {
            batchSize = 50;
        }
        if (endpointUrl != null && !endpointUrl.isBlank()) {
            try {
                URI uri = URI.create(endpointUrl);
                if (uri.getScheme() == null || (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https"))) {
                    throw new IllegalArgumentException("crm.ses.endpoint-url must have http or https scheme");
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("crm.ses.endpoint-url is invalid: " + e.getMessage(), e);
            }
        }
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "crm.dynamodb")
public record DynamoDbProperties(
    String region,
    String endpointUrl,
    String auditTableName,
    int maxDeliveryAttempts,
    long backoffBaseMs,
    int batchSize
) {

    public DynamoDbProperties {
        if (region == null || region.isBlank()) {
            region = "ap-southeast-1";
        }
        if (auditTableName == null || auditTableName.isBlank()) {
            auditTableName = "crm-audit-events";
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
                    throw new IllegalArgumentException("crm.dynamodb.endpoint-url must have http or https scheme");
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("crm.dynamodb.endpoint-url is invalid: " + e.getMessage(), e);
            }
        }
    }
}

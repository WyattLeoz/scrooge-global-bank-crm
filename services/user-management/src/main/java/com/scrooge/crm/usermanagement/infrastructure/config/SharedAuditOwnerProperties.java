package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.audit.AuditOwnerPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Deployment identity and request limits for the shared audit owner. */
@ConfigurationProperties("crm.audit-owner")
public record SharedAuditOwnerProperties(String legalEntityId, int maxEncryptedPayloadBytes)
        implements AuditOwnerPolicy {

    public SharedAuditOwnerProperties {
        if (legalEntityId == null || legalEntityId.isBlank() || legalEntityId.length() > 64) {
            throw new IllegalArgumentException("crm.audit-owner.legal-entity-id must contain 1 to 64 characters");
        }
        if (maxEncryptedPayloadBytes < 1 || maxEncryptedPayloadBytes > 1_048_576) {
            throw new IllegalArgumentException(
                    "crm.audit-owner.max-encrypted-payload-bytes must be between 1 and 1048576");
        }
    }
}

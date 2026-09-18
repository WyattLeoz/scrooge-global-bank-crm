package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Safety delay before a private operator may replace an uncertain password transition. */
@ConfigurationProperties("crm.credential-transition-reconciliation")
public record CredentialTransitionReconciliationProperties(@DefaultValue("15m") Duration minimumAge) {

    public CredentialTransitionReconciliationProperties {
        if (minimumAge == null || minimumAge.isNegative() || minimumAge.isZero()) {
            throw new IllegalArgumentException("crm.credential-transition-reconciliation.minimum-age must be positive");
        }
    }
}

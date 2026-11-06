package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Comma-separated staff emails that may be activated without an authenticator app. Empty exempts nobody. */
@ConfigurationProperties("crm.totp-exemption")
public record TotpExemptionProperties(String emails) {}

package com.scrooge.crm.usermanagement.infrastructure.config;
import org.springframework.boot.context.properties.ConfigurationProperties;
/** Secret identifier only; the root email value is never configuration. */
@ConfigurationProperties("crm.root-bootstrap")
public record RootBootstrapProperties(String emailSecretId) {}

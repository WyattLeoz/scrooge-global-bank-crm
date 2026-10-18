package com.scrooge.crm.usermanagement.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Secret identifier only; the staff list itself is never configuration. Empty switches seeding off. */
@ConfigurationProperties("crm.staff-seed")
public record StaffSeedProperties(String secretId) {}

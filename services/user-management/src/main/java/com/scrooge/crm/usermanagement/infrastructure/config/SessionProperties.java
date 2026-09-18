package com.scrooge.crm.usermanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Session deadlines, bound from configuration.
 *
 * <p>Confirmed project settings, not durations specified by the brief, so they
 * @param inactivityTimeout  time without qualifying user activity before expiry
 * @param absoluteTimeout    ceiling from initial authentication; never extended
 */
@ConfigurationProperties("crm.session")
public record SessionProperties(Duration inactivityTimeout, Duration absoluteTimeout) {}

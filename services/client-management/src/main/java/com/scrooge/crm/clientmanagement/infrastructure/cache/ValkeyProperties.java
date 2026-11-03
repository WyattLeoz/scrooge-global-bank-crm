package com.scrooge.crm.clientmanagement.infrastructure.cache;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The Valkey (ElastiCache) primary endpoint for the transaction page cache. A blank host turns the
 * cache off. Timeouts are short: an unreachable cache must cost a page load almost nothing.
 */
@ConfigurationProperties("crm.cache.valkey")
public record ValkeyProperties(
    String host,
    Integer port,
    Boolean tls,
    Duration ttl,
    Duration timeout,
    Duration retryAfter
) {

    public ValkeyProperties {
        port = port == null ? 6379 : port;
        tls = tls != null && tls;
        ttl = ttl == null ? Duration.ofSeconds(60) : ttl;
        timeout = timeout == null ? Duration.ofMillis(200) : timeout;
        retryAfter = retryAfter == null ? Duration.ofSeconds(30) : retryAfter;
    }

    boolean enabled() {
        return host != null && !host.isBlank();
    }
}

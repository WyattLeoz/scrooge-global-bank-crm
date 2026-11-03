package com.scrooge.crm.clientmanagement.infrastructure.cache;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageCache;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The transaction page cache: Valkey when {@code CRM_VALKEY_HOST} is set, otherwise none. Shared by the
 * web service, which reads and fills it, and the importer, which clears it after every run.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ValkeyProperties.class)
public class TransactionPageCacheConfig {

    @Bean
    TransactionPageCache transactionPageCache(ValkeyProperties properties, Clock clock) {
        return properties.enabled() ? new ValkeyTransactionPageCache(properties, clock) : TransactionPageCache.none();
    }
}

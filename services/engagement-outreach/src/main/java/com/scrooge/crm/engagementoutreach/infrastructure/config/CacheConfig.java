package com.scrooge.crm.engagementoutreach.infrastructure.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * Turns on Spring's cache abstraction (Caffeine, configured under {@code spring.cache}). Kept out
 * of the application class so test slices without a cache manager still start.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig {
}

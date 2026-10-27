package com.scrooge.crm.engagementoutreach.infrastructure.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** One-shot maintenance processes do not start scheduled background workers. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "crm.outreach.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledWorkersConfig { }

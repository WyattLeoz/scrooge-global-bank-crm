package com.scrooge.crm.engagementoutreach.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Replica background workers, such as the event dispatcher, run on Spring's scheduler. */
@Configuration
@EnableScheduling
public class ScheduledWorkersConfig { }

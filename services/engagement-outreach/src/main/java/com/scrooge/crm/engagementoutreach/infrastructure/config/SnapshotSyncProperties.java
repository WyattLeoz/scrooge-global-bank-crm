package com.scrooge.crm.engagementoutreach.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Explicit rollout switch: do not enable before Stage C guards and source configuration rollout. */
@ConfigurationProperties("crm.outreach.snapshot-sync")
public record SnapshotSyncProperties(@DefaultValue("false") boolean enabled) { }

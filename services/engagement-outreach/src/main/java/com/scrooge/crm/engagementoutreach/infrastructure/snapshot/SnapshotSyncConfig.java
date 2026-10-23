package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.*;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import io.micrometer.core.instrument.MeterRegistry;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SnapshotSyncProperties.class)
public class SnapshotSyncConfig {
    @Bean @Lazy
    SnapshotFeed snapshotFeed(IntegrationClients clients, ObjectMapper mapper) { return new HttpSnapshotFeed(clients, mapper); }
    @Bean
    SnapshotSyncJob snapshotSyncJob(DataSource dataSource, SnapshotCheckpoints checkpoints, SnapshotPublisher publisher,
            ObjectProvider<SnapshotFeed> source, ModeProperties mode, SnapshotSyncProperties config,
            IntegrationProperties integration, BusinessCalendar calendar, MeterRegistry meters) {
        return new SnapshotSyncJob(dataSource, checkpoints, publisher, source::getObject, mode, config, integration, calendar, meters);
    }
}

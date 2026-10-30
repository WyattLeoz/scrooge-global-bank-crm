package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.workflow.*;

import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reuses Spring scheduling and the service database. Disabled unless explicitly enabled. Capture
 * only.
 */
@Component
@ConditionalOnProperty(name = "crm.outreach.workflow.worker-enabled", havingValue = "true")
class WorkflowWorker {
    private final JdbcTemplate jdbc;
    private final OutreachEntity entity;
    private final WorkflowExecutionService runner;

    WorkflowWorker(JdbcTemplate jdbc, OutreachEntity entity, WorkflowExecutionService runner) {
        this.jdbc = jdbc;
        this.entity = entity;
        this.runner = runner;
    }

    record Work(UUID id, String owner) {}

    @Scheduled(fixedDelayString = "${crm.outreach.workflow.poll-ms:60000}")
    public void due() {
        var work =
                jdbc.query(
                        "SELECT w.workflow_id,w.owner_id FROM outreach_workflow w JOIN campaign c"
                            + " USING(campaign_id) WHERE c.legal_entity_id=? AND w.owner_id<>? AND"
                            + " w.published_version IS NOT NULL ORDER BY w.workflow_id",
                        (rs, row) -> new Work(rs.getObject(1, UUID.class), rs.getString(2)),
                        entity.entity(),
                        WorkflowStore.SHARED);
        for (var w : work)
            try {
                runner.tick(w.owner(), w.id());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(WorkflowWorker.class)
                        .warn("Workflow tick deferred: {}", e.getClass().getSimpleName());
            }
    }
}

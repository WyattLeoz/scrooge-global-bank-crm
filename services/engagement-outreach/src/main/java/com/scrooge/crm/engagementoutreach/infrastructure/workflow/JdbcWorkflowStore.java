package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import com.scrooge.crm.engagementoutreach.domain.admin.AdminValidationException;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDefinition;
import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowStore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcWorkflowStore implements WorkflowStore {
    private final JdbcTemplate jdbc;
    private final OutreachEntity entity;

    public JdbcWorkflowStore(JdbcTemplate jdbc, OutreachEntity entity) {
        this.jdbc = jdbc;
        this.entity = entity;
    }

    private static final String SELECT =
            "SELECT w.* FROM outreach_workflow w JOIN campaign c USING(campaign_id) WHERE"
                    + " c.legal_entity_id=? ";

    public List<Workflow> list(String owner) {
        return jdbc.query(
                SELECT + "AND w.owner_id=? ORDER BY w.workflow_id",
                this::workflow,
                entity.entity(),
                owner);
    }

    public Workflow get(UUID id, boolean lock) {
        var found =
                jdbc.query(
                        SELECT + "AND w.workflow_id=?" + (lock ? " FOR UPDATE OF w, c" : ""),
                        this::workflow,
                        entity.entity(),
                        id);
        if (found.isEmpty()) throw new AdminValidationException("workflowId", "Workflow not found");
        return found.getFirst();
    }

    public Workflow save(
            UUID id,
            UUID campaignId,
            String owner,
            WorkflowDefinition draft,
            long expectedRevision) {
        if (expectedRevision == 0) {
            int added =
                    jdbc.update(
                            "INSERT INTO outreach_workflow(workflow_id,campaign_id,owner_id,draft)"
                                    + " VALUES (?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
                            id,
                            campaignId,
                            owner,
                            WorkflowDefinition.JSON.writeValueAsString(draft));
            if (added == 0) throw conflict();
        } else {
            int changed =
                    jdbc.update(
                            "UPDATE outreach_workflow SET draft=?::jsonb, revision=revision+1 WHERE"
                                + " workflow_id=? AND owner_id=? AND campaign_id=? AND revision=?",
                            WorkflowDefinition.JSON.writeValueAsString(draft),
                            id,
                            owner,
                            campaignId,
                            expectedRevision);
            if (changed == 0) throw conflict();
        }
        return get(id, false);
    }

    public Version publish(UUID id, Instant now) {
        Workflow w = get(id, true);
        Version version = new Version(UUID.randomUUID(), id, w.draft().validate(), now);
        jdbc.update(
                "INSERT INTO outreach_workflow_version VALUES (?,?,?::jsonb,?)",
                version.id(),
                id,
                WorkflowDefinition.JSON.writeValueAsString(version.definition()),
                time(now));
        jdbc.update(
                "UPDATE outreach_workflow SET published_version=?,paused=false,revision=revision+1"
                        + " WHERE workflow_id=?",
                version.id(),
                id);
        return version;
    }

    public Version version(UUID id) {
        return jdbc.queryForObject(
                "SELECT v.* FROM outreach_workflow_version v JOIN outreach_workflow w"
                    + " USING(workflow_id) JOIN campaign c USING(campaign_id) WHERE v.version_id=?"
                    + " AND c.legal_entity_id=?",
                (rs, row) ->
                        new Version(
                                id,
                                rs.getObject("workflow_id", UUID.class),
                                WorkflowDefinition.parse(rs.getString("definition")),
                                rs.getObject("published_at", OffsetDateTime.class).toInstant()),
                id,
                entity.entity());
    }

    public void control(UUID id, boolean paused, boolean stopped) {
        jdbc.update(
                "UPDATE outreach_workflow SET paused=?,stopped=?,revision=revision+1 WHERE"
                        + " workflow_id=?",
                paused,
                stopped,
                id);
    }

    public List<Run> runs(UUID id) {
        return jdbc.query(
                "SELECT payload FROM outreach_workflow_run WHERE workflow_id=? ORDER BY run_id",
                (rs, row) -> WorkflowDefinition.JSON.readValue(rs.getString(1), Run.class),
                id);
    }

    public boolean insert(Run run) {
        return jdbc.update(
                        "INSERT INTO outreach_workflow_run VALUES (?,?,?,?,?,?,?::jsonb) ON"
                                + " CONFLICT DO NOTHING",
                        run.id(),
                        run.workflowId(),
                        run.versionId(),
                        run.campaignId(),
                        run.clientId(),
                        run.occasion(),
                        WorkflowDefinition.JSON.writeValueAsString(run))
                == 1;
    }

    public void update(Run run) {
        jdbc.update(
                "UPDATE outreach_workflow_run SET payload=?::jsonb WHERE run_id=?",
                WorkflowDefinition.JSON.writeValueAsString(run),
                run.id());
        if (run.sentAt() != null && run.progress().isEmpty())
            jdbc.update(
                    "INSERT INTO"
                        + " outreach_workflow_dispatch(run_id,client_id,campaign_id,reserved_at)"
                        + " VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                    run.id(),
                    run.clientId(),
                    run.campaignId(),
                    time(run.sentAt()));
    }

    public boolean reserveDispatch(Run run, String stepId, Instant at) {
        return jdbc.update(
                        "INSERT INTO"
                            + " outreach_workflow_dispatch(run_id,client_id,campaign_id,reserved_at,step_id)"
                            + " VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",
                        run.id(),
                        run.clientId(),
                        run.campaignId(),
                        time(at),
                        stepId)
                == 1;
    }

    public List<OutboundAttempt> dispatches(UUID clientId) {
        return jdbc.query(
                "SELECT d.* FROM outreach_workflow_dispatch d JOIN campaign c USING(campaign_id)"
                        + " WHERE d.client_id=? AND c.legal_entity_id=?",
                (rs, row) ->
                        new OutboundAttempt(
                                rs.getObject("reserved_at", OffsetDateTime.class).toInstant(),
                                rs.getObject("campaign_id", UUID.class)),
                clientId,
                entity.entity());
    }

    private Workflow workflow(ResultSet rs, int row) throws SQLException {
        return new Workflow(
                rs.getObject("workflow_id", UUID.class),
                rs.getObject("campaign_id", UUID.class),
                rs.getString("owner_id"),
                WorkflowDefinition.parse(rs.getString("draft")),
                rs.getLong("revision"),
                rs.getObject("published_version", UUID.class),
                rs.getBoolean("paused"),
                rs.getBoolean("stopped"));
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static AdminValidationException conflict() {
        return new AdminValidationException(
                "revision",
                "Draft changed or campaign already has a workflow; reload before saving");
    }
}

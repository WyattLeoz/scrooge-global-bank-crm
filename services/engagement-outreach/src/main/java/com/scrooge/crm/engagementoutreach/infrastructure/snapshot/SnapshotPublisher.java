package com.scrooge.crm.engagementoutreach.infrastructure.snapshot;

import static com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed.require;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFeed;
import com.scrooge.crm.engagementoutreach.domain.snapshot.SnapshotFault;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignCatalog;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Atomic live publication: no committed client facts without matching derived state and marker. */
@Service
public class SnapshotPublisher {
    private final SnapshotCheckpoints checkpoints;
    private final com.scrooge.crm.engagementoutreach.infrastructure.scope.PublicationContext publication;
    private final TransactionTemplate tx;
    private final EntityManager entityManager;
    private final EngagementService engagement;
    private final MembershipService memberships;
    private final ClientClosureRepository closures;
    private final DomainEventPublisher events;
    private final CampaignCatalog catalog;
    private final BusinessCalendar calendar;

    public SnapshotPublisher(SnapshotCheckpoints checkpoints, PlatformTransactionManager manager,
            EntityManager entityManager, EngagementService engagement, MembershipService memberships,
            ClientClosureRepository closures, DomainEventPublisher events, CampaignCatalog catalog, BusinessCalendar calendar,
            com.scrooge.crm.engagementoutreach.infrastructure.scope.PublicationContext publication) {
        this.publication = publication;
        this.checkpoints = checkpoints; this.entityManager = entityManager; this.engagement = engagement;
        this.memberships = memberships; this.closures = closures; this.events = events;
        this.catalog = catalog; this.calendar = calendar;
        tx = new TransactionTemplate(manager); tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(30);
    }
    public boolean publish(UUID runId) {
        return publication.evaluate(() -> tx.execute(status -> {
            checkpoints.jdbc().execute("SET LOCAL lock_timeout = '5s'");
            checkpoints.jdbc().execute("SET LOCAL statement_timeout = '30s'");
            checkpoints.jdbc().queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class,
                    com.scrooge.crm.engagementoutreach.infrastructure.scope.PublicationContext.GENERATION_LOCK);
            var run = checkpoints.get(runId, true);
            if (run.phase().equals("PUBLISHED")) return false;
            require(run.phase().equals("READY") && run.count() == run.manifest().totalClients());
            run.manifest().validate(run.entity(), calendar.now());
            var jdbc = checkpoints.jdbc();
            // EXCLUSIVE permits ordinary readers of the previous generation, but serializes
            // mutation/row-lock paths, including existing nightly and campaign refresh code.
            // Lock timeout/deadlock aborts this whole transaction; READY staging remains retryable.
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("SET LOCAL statement_timeout = '30s'");
            jdbc.execute("""
                LOCK TABLE engagement_state, campaign, client_profile_snapshot, campaign_membership,
                    client_closure, scheduled_callback, contact_attempt, channel_suppression IN EXCLUSIVE MODE
                """);
            checkpoints.requireLocal(run.entity(), run.caller());
            entityManager.clear();
            jdbc.queryForList("SELECT client_id FROM engagement_state ORDER BY client_id FOR UPDATE", UUID.class);
            var previous = jdbc.queryForList("SELECT manifest::text FROM snapshot_publication WHERE singleton = 1", String.class);
            String digest = checkpoints.contentDigest(runId);
            if (!previous.isEmpty()) {
                var old = checkpoints.mapper().readValue(previous.getFirst(), SnapshotFeed.Manifest.class);
                require(!run.manifest().capturedAt().isBefore(old.capturedAt()));
                if (old.snapshotId().equals(run.manifest().snapshotId())) {
                    require(old.equals(run.manifest()) && digest.equals(jdbc.queryForObject(
                            "SELECT content_digest FROM snapshot_publication WHERE singleton = 1", String.class)));
                    checkpoints.finish(runId, "PUBLISHED", null, calendar.now());
                    return false;
                }
            }
            // Re-validate staged facts before any live mutation (including after a process restart).
            List<SnapshotFeed.Facts> incoming = jdbc.query("SELECT payload::text FROM snapshot_sync_client WHERE run_id = ? ORDER BY client_id",
                    (rs, row) -> checkpoints.mapper().readValue(rs.getString(1), SnapshotFeed.Facts.class), runId);
            require(incoming.size() == run.manifest().totalClients());
            incoming.forEach(f -> f.validate(run.manifest()));
            var reappeared = jdbc.queryForList("""
                SELECT s.client_id FROM client_profile_snapshot s JOIN snapshot_sync_client c ON c.client_id = s.client_id
                WHERE c.run_id = ? AND s.client_lifecycle = 'DELETED' AND c.payload->>'clientLifecycle' <> 'DELETED'
                """, UUID.class, runId);
            for (UUID id : reappeared) jdbc.update("INSERT INTO snapshot_sync_anomaly VALUES (?, ?, 'SOURCE_REAPPEARED') ON CONFLICT DO NOTHING", runId, id);
            jdbc.update("""
                INSERT INTO client_profile_snapshot(client_id, legal_entity_id, owning_agent_id, display_name,
                    date_of_birth, relationship_start, client_lifecycle, verification_status, account_types,
                    active_account_count, total_initial_deposit, source, synced_at)
                SELECT client_id, payload->>'legalEntityId', payload->>'owningAgentId', payload->>'displayName',
                    (payload->>'dateOfBirth')::date, (payload->>'relationshipStart')::date,
                    payload->>'clientLifecycle', payload->>'verificationStatus',
                    ARRAY(SELECT jsonb_array_elements_text(payload->'accountTypes'))::varchar(40)[],
                    (payload->>'activeAccountCount')::integer, (payload->>'totalInitialDeposit')::numeric, 'SYNC', ?
                FROM snapshot_sync_client WHERE run_id = ?
                ON CONFLICT (client_id) DO UPDATE SET legal_entity_id = EXCLUDED.legal_entity_id,
                    owning_agent_id = EXCLUDED.owning_agent_id, display_name = EXCLUDED.display_name,
                    date_of_birth = EXCLUDED.date_of_birth, relationship_start = EXCLUDED.relationship_start,
                    client_lifecycle = EXCLUDED.client_lifecycle, verification_status = EXCLUDED.verification_status,
                    account_types = EXCLUDED.account_types, active_account_count = EXCLUDED.active_account_count,
                    total_initial_deposit = EXCLUDED.total_initial_deposit, source = 'SYNC', synced_at = EXCLUDED.synced_at
                """, SnapshotCheckpoints.time(run.manifest().capturedAt()), runId);
            jdbc.update("""
                UPDATE client_profile_snapshot s SET client_lifecycle = 'DELETED', synced_at = ?
                WHERE s.source = 'SYNC' AND s.legal_entity_id = ?
                  AND NOT EXISTS (SELECT 1 FROM snapshot_sync_client c WHERE c.run_id = ? AND c.client_id = s.client_id)
                """, SnapshotCheckpoints.time(run.manifest().capturedAt()), run.entity(), runId);
            var deleted = jdbc.queryForList("SELECT client_id FROM client_profile_snapshot WHERE client_lifecycle = 'DELETED' ORDER BY client_id", UUID.class);
            var closing = new java.util.HashSet<>(deleted); closing.addAll(reappeared);
            for (UUID id : closing.stream().sorted(SnapshotFeed::compare).toList()) {
                if (closures.findByClientIdAndReopenedAtIsNull(id).isEmpty()) {
                    var closure = closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), id,
                            ClosureReason.CLIENT_DELETED, "system:sync", calendar.now(), null));
                    events.publish(EventType.CLIENT_OUTREACH_CLOSED, id, "system:sync", Map.of(
                            "closureId", closure.getClosureId(), "reason", ClosureReason.CLIENT_DELETED, "closedAt", calendar.now()));
                }
                jdbc.update("UPDATE scheduled_callback SET status = 'CANCELLED', resolved_at = ? WHERE client_id = ? AND status = 'OPEN'",
                        SnapshotCheckpoints.time(calendar.now()), id);
            }
            jdbc.update("""
                UPDATE campaign_membership m SET owning_agent_id = s.owning_agent_id
                FROM client_profile_snapshot s WHERE s.client_id = m.client_id
                """);
            jdbc.update("""
                UPDATE scheduled_callback c SET agent_id = s.owning_agent_id
                FROM client_profile_snapshot s WHERE s.client_id = c.client_id AND c.status = 'OPEN'
                """);
            catalog.evict();
            for (UUID id : jdbc.queryForList("SELECT client_id FROM client_profile_snapshot ORDER BY client_id", UUID.class)) {
                engagement.refresh(id, calendar.now(), "system:sync", null);
                entityManager.flush();
                memberships.recomputeForClient(id, calendar.now());
                entityManager.flush();
            }
            jdbc.update("""
                UPDATE campaign_membership m SET status = 'INELIGIBLE', status_reason = 'CLIENT_DELETED',
                    priority_score = NULL, priority_tier = NULL, available_from = NULL
                FROM client_profile_snapshot s WHERE s.client_id = m.client_id AND s.client_lifecycle = 'DELETED'
                    AND m.status IN ('ELIGIBLE','CALLBACK_HELD','LIMITED','CAPPED')
                """);
            run.manifest().validate(run.entity(), calendar.now()); // A long publication cannot renew stale data.
            jdbc.update("""
                INSERT INTO snapshot_publication VALUES (1, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                ON CONFLICT(singleton) DO UPDATE SET run_id = EXCLUDED.run_id, legal_entity_id = EXCLUDED.legal_entity_id,
                    caller_id = EXCLUDED.caller_id, manifest = EXCLUDED.manifest, content_digest = EXCLUDED.content_digest,
                    published_at = EXCLUDED.published_at
                """, run.id(), run.entity(), run.caller(), checkpoints.json(run.manifest()), digest, SnapshotCheckpoints.time(calendar.now()));
            checkpoints.finish(run.id(), "PUBLISHED", null, calendar.now());
            return true;
        }));
    }
}

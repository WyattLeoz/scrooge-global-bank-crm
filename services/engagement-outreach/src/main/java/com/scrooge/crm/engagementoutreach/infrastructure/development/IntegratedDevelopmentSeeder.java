package com.scrooge.crm.engagementoutreach.infrastructure.development;

import com.scrooge.crm.engagementoutreach.domain.attempt.*;
import com.scrooge.crm.engagementoutreach.domain.campaign.*;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.client.*;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.scope.PublishedDataUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.scope.PublicationContext;
import com.scrooge.crm.engagementoutreach.infrastructure.scope.PublishedOperationBoundary;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Inserts only Outreach-owned fixtures for the actual, synchronized shared-development clients. */
@Component
public class IntegratedDevelopmentSeeder {
    private static final String ACTOR = "system:development-seed";
    private static final long SEED_LOCK = 0x444556534545444cL;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final OutreachEntity entity;
    private final PublishedOperationBoundary publication;
    private final ClientProfileSnapshotRepository snapshots;
    private final ClientEngagementRepository engagements;
    private final CampaignRepository campaigns;
    private final CampaignCatalog catalog;
    private final ContactAttemptRepository attempts;
    private final ScheduledCallbackRepository callbacks;
    private final CampaignMembershipRepository memberships;
    private final EngagementService engagement;
    private final MembershipService membership;
    private final BusinessCalendar calendar;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public IntegratedDevelopmentSeeder(JdbcTemplate jdbc, EntityManager em, OutreachEntity entity,
            PublishedOperationBoundary publication, ClientProfileSnapshotRepository snapshots,
            ClientEngagementRepository engagements, CampaignRepository campaigns, CampaignCatalog catalog,
            ContactAttemptRepository attempts, ScheduledCallbackRepository callbacks,
            CampaignMembershipRepository memberships, EngagementService engagement, MembershipService membership,
            BusinessCalendar calendar, ObjectMapper json, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.em = em; this.entity = entity; this.publication = publication;
        this.snapshots = snapshots; this.engagements = engagements; this.campaigns = campaigns;
        this.catalog = catalog; this.attempts = attempts; this.callbacks = callbacks;
        this.memberships = memberships; this.engagement = engagement; this.membership = membership;
        this.calendar = calendar; this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(30);
    }

    public record Report(int clients, int insertedAttempts, int completedOrPreserved) { }

    public Report seedOnce() {
        return seedOnce(Instant.EPOCH);
    }

    public Report seedOnce(Instant minimumCapture) {
        if (!entity.integrated()) throw new IllegalStateException("Development maintenance requires integrated mode");
        List<UUID> clients = guarded(() -> {
            String captured = jdbc.queryForObject("SELECT manifest->>'capturedAt' FROM snapshot_publication WHERE legal_entity_id=?", String.class, entity.entity());
            if (captured == null || Instant.parse(captured).isBefore(minimumCapture)) throw new PublishedDataUnavailableException();
            return snapshots.findAll().stream().filter(c -> slot(c) >= 0)
                    .map(ClientProfileSnapshot::getClientId).sorted().toList();
        });
        if (clients.isEmpty()) return new Report(0, 0, 0);
        guarded(() -> { ensureCampaign(false); ensureCampaign(true); return null; });
        int inserted = 0;
        for (UUID client : clients) inserted += guarded(() -> seedClient(client));
        return new Report(clients.size(), inserted, clients.size() - inserted);
    }

    /** Held through each commit: publication cannot change underneath fixture decisions. */
    private <T> T guarded(Supplier<T> work) {
        return transaction.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("SET LOCAL statement_timeout = '30s'");
            jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(?)", Object.class, PublicationContext.GENERATION_LOCK);
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, SEED_LOCK);
            publication.requireFresh();
            T result = work.get();
            em.flush();
            publication.requireFresh();
            return result;
        });
    }

    private void ensureCampaign(boolean sales) {
        String key = "campaign:" + (sales ? "sales" : "lifecycle");
        UUID id = campaignId(sales);
        if (completed(key)) return; // A campaign intentionally removed later is not resurrected.
        if (!campaigns.existsById(id)) {
            var criteria = json.readTree(sales
                    ? "{\"all\":[{\"field\":\"accountTypes\",\"op\":\"includes\",\"value\":\"Savings\"}]}"
                    : "{\"all\":[{\"field\":\"engagementState\",\"op\":\"in\",\"value\":[\"QUIET\",\"DORMANT\"]}]}");
            var fit = json.readTree("[]");
            CriteriaParser.parse(criteria);
            CriteriaParser.parseProductFit(fit);
            campaigns.saveAndFlush(new Campaign(id, entity.entity(),
                    sales ? "[DEV] Savings customer outreach" : "[DEV] Client reactivation",
                    "Synthetic development campaign; safe to edit. Created once, never reset by deployments.",
                    sales ? CampaignKind.SALES : CampaignKind.LIFECYCLE,
                    sales ? Product.FIXED_DEPOSIT : null, CampaignStatus.ACTIVE,
                    calendar.today().minusDays(7), sales ? calendar.today().plusYears(1) : null,
                    5, criteria, fit, BigDecimal.ZERO, ACTOR, calendar.now()));
        }
        receipt(key, "SEEDED");
        catalog.evict();
    }

    private int seedClient(UUID id) {
        String key = "client:" + id;
        if (completed(key)) return 0;
        var client = snapshots.findById(id).orElse(null);
        if (client == null || slot(client) < 0) return 0; // Removed/reassigned between transactions.
        int slot = slot(client);
        // Same lock as live logging; no history is inserted over activity performed by a user.
        engagements.lockForWrite(id).orElseThrow(() -> new IllegalStateException("Published client has no engagement"));
        int existing = jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM contact_attempt WHERE client_id=?)
                 + (SELECT count(*) FROM client_closure WHERE client_id=?)
                 + (SELECT count(*) FROM scheduled_callback WHERE client_id=?)
                 + (SELECT count(*) FROM channel_suppression WHERE client_id=?)
            """, Integer.class, id, id, id, id);
        if (existing > 0) { receipt(key, "EXISTING_ACTIVITY"); return 0; }
        Instant now = calendar.now();
        engagement.refresh(id, now, ACTOR, null);
        membership.recomputeForClient(id, now);
        var campaign = campaigns.findById(campaignId(true)).orElse(null);
        var member = memberships.findById(new CampaignMembership.Id(campaignId(true), id)).orElse(null);
        if (slot >= 3 || campaign == null || member == null || member.getStatus() != MembershipStatus.ELIGIBLE
                || campaign.getStatus() != CampaignStatus.ACTIVE) {
            receipt(key, "INELIGIBLE");
            return 0;
        }
        Instant occurred = now.minus(Duration.ofDays(3));
        if (calendar.dateOf(occurred).isBefore(client.getRelationshipStart())
                || calendar.dateOf(occurred).isBefore(campaign.getStartDate())
                || (campaign.getEndDate() != null && calendar.dateOf(occurred).isAfter(campaign.getEndDate()))) {
            receipt(key, "INELIGIBLE"); return 0;
        }
        Outcome outcome = switch (slot) {
            case 0 -> Outcome.CONNECTED;
            case 1 -> Outcome.NO_ANSWER;
            default -> Outcome.CALLBACK_REQUESTED;
        };
        UUID attempt = DevelopmentSeedIds.id(DevelopmentSeedIds.VERSION + ":attempt:" + id);
        Instant due = outcome == Outcome.CALLBACK_REQUESTED ? calendar.startOfTomorrow().plus(Duration.ofHours(10)) : null;
        var score = membership.scoreAt(id, campaign.getCampaignId(), occurred);
        attempts.saveAndFlush(new ContactAttempt(attempt, id, client.getOwningAgentId(), campaign.getCampaignId(),
                Direction.OUTBOUND, Channel.PHONE, Purpose.CAMPAIGN, outcome,
                outcome == Outcome.NO_ANSWER ? 0 : 120, "[DEV] Synthetic outreach history", due,
                occurred, now, ACTOR, score.score(), score.tier().name(), List.of(),
                "dev-seed-" + attempt, AttemptSource.DEMO_SEED));
        if (due != null) callbacks.saveAndFlush(new ScheduledCallback(
                DevelopmentSeedIds.id(DevelopmentSeedIds.VERSION + ":callback:" + id), id,
                client.getOwningAgentId(), campaign.getCampaignId(), due, attempt, CallbackStatus.OPEN));
        engagement.refresh(id, now, ACTOR, attempt);
        membership.recomputeForClient(id, now);
        receipt(key, "SEEDED");
        return 1;
    }

    public UUID campaignId(boolean sales) {
        return DevelopmentSeedIds.id(DevelopmentSeedIds.VERSION + ":" + entity.entity() + ":campaign:" + (sales ? "sales" : "lifecycle"));
    }

    /** Only UUIDs matching the shared client's current owning Agent are eligible. */
    static int slot(ClientProfileSnapshot client) {
        if (client.getSource() != SnapshotSource.SYNC || client.getClientLifecycle() == ClientLifecycle.DELETED) return -1;
        for (int slot = 0; slot < 5; slot++) {
            if (DevelopmentSeedIds.client(client.getOwningAgentId(), slot).equals(client.getClientId())) return slot;
        }
        return -1;
    }

    private boolean completed(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM development_seed_receipt WHERE seed_version=? AND fixture_key=?",
                Integer.class, DevelopmentSeedIds.VERSION, entity.entity() + ":" + key) > 0;
    }

    private void receipt(String key, String disposition) {
        jdbc.update("INSERT INTO development_seed_receipt(seed_version,fixture_key,completed_at,disposition) VALUES (?,?,?,?)",
                DevelopmentSeedIds.VERSION, entity.entity() + ":" + key, java.sql.Timestamp.from(calendar.now()), disposition);
    }
}

package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptSource;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttempt;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttemptRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignCatalog;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppression;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppressionRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.client.SnapshotSource;
import com.scrooge.crm.engagementoutreach.domain.demo.DemoResetPort;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.PriorityScore;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementService;
import com.scrooge.crm.engagementoutreach.domain.membership.MembershipService;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.infrastructure.config.DemoProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ModeProperties;
import com.scrooge.crm.engagementoutreach.infrastructure.config.OutreachMode;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Loads the demo seed (spec §13) in demo mode when {@code crm.outreach.demo.seed-on-startup}
 * is on. Every date is shifted by (today - anchor) days so the demo looks the same whenever it
 * runs. Rows are inserted by their fixed UUIDs only if missing, so loading twice changes
 * nothing. The engine then derives engagement from the loaded facts; nothing derived is in the
 * seed.
 */
@Component
public class DemoSeedLoader implements DemoResetPort {

    static final String SEEDED_BY = "system:demo-seed";
    private static final String LEGAL_ENTITY = "sg";
    private static final Logger LOG = LoggerFactory.getLogger(DemoSeedLoader.class);

    private final ModeProperties mode;
    private final DemoProperties demo;
    private final ObjectMapper json;
    private final BusinessCalendar calendar;
    private final TransactionTemplate transaction;
    private final EntityManager entityManager;
    private final ClientProfileSnapshotRepository snapshots;
    private final CampaignRepository campaigns;
    private final ContactAttemptRepository attempts;
    private final ClientClosureRepository closures;
    private final ChannelSuppressionRepository suppressions;
    private final ScheduledCallbackRepository callbacks;
    private final EngagementService engagement;
    private final MembershipService membership;
    private final CampaignCatalog catalog;

    public DemoSeedLoader(ModeProperties mode, DemoProperties demo, ObjectMapper json, BusinessCalendar calendar,
            TransactionTemplate transaction, EntityManager entityManager, ClientProfileSnapshotRepository snapshots,
            CampaignRepository campaigns, ContactAttemptRepository attempts, ClientClosureRepository closures,
            ChannelSuppressionRepository suppressions, ScheduledCallbackRepository callbacks,
            EngagementService engagement, MembershipService membership, CampaignCatalog catalog) {
        this.mode = mode;
        this.demo = demo;
        this.json = json;
        this.calendar = calendar;
        this.transaction = transaction;
        this.entityManager = entityManager;
        this.snapshots = snapshots;
        this.campaigns = campaigns;
        this.attempts = attempts;
        this.closures = closures;
        this.suppressions = suppressions;
        this.callbacks = callbacks;
        this.engagement = engagement;
        this.membership = membership;
        this.catalog = catalog;
    }

    @EventListener(ApplicationReadyEvent.class)
    void loadOnStartup() {
        if (mode.mode() == OutreachMode.DEMO && demo.seedOnStartup()) {
            load();
        }
    }

    /** Every outreach table, children first. */
    private static final String TRUNCATE_ALL = """
            TRUNCATE outreach_workflow_dispatch, outreach_workflow_run, outreach_workflow_version, outreach_workflow, shared_audit_envelope, event_delivery, domain_event, attempt_log_response, scheduled_callback, campaign_membership,
                     engagement_transition, engagement_state, client_closure, channel_suppression, contact_attempt,
                     campaign, client_profile_snapshot, scheduled_job_run
            """;

    /**
     * Demo mode only: deletes everything, including attempts logged during the demo, and loads the
     * seed again. Replaces the old frontend's "refresh the page to reset".
     */
    @Override
    public Optional<Map<String, Integer>> reset() {
        return switch (mode.mode()) {
            case DEMO -> {
                transaction.executeWithoutResult(status -> {
                    entityManager.clear();
                    entityManager.createNativeQuery(TRUNCATE_ALL).executeUpdate();
                });
                catalog.evict();
                LoadReport report = load();
                Map<String, Integer> loaded = new LinkedHashMap<>();
                loaded.put("clients", report.clients());
                loaded.put("campaigns", report.campaigns());
                loaded.put("attempts", report.attempts());
                loaded.put("closures", report.closures());
                loaded.put("suppressions", report.suppressions());
                loaded.put("callbacks", report.callbacks());
                loaded.put("memberships", report.membershipChanges());
                loaded.put("scoredAttempts", report.scoredAttempts());
                yield Optional.of(loaded);
            }
            case INTEGRATED -> Optional.empty();
        };
    }

    /** Loads the committed fixture and derives engagement for every client. Safe to call repeatedly. */
    public LoadReport load() {
        return load(read());
    }

    /**
     * Loads a fixture in the seed format from a file, such as the load-test data set
     * ({@code generate_seed.py --load}, step 20).
     */
    public LoadReport load(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return load(json.readValue(in, SeedFixture.class));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    private LoadReport load(SeedFixture fixture) {
        Instant now = calendar.now();
        Shift shift = new Shift(ChronoUnit.DAYS.between(fixture.anchor(), calendar.dateOf(now)));
        LoadReport report = transaction.execute(status -> insert(fixture, shift, now));
        LOG.info("Demo seed loaded: {} (dates shifted by {} days)", report, shift.days());
        return report;
    }

    SeedFixture read() {
        try (InputStream in = new ClassPathResource(SeedFixture.LOCATION).getInputStream()) {
            return json.readValue(in, SeedFixture.class);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + SeedFixture.LOCATION, e);
        }
    }

    private LoadReport insert(SeedFixture fixture, Shift shift, Instant now) {
        int clients = insertMissing(snapshots, fixture.clients(), SeedFixture.Client::clientId, c ->
                new ClientProfileSnapshot(c.clientId(), LEGAL_ENTITY, c.owningAgentId(), c.displayName(),
                        shift.date(c.dateOfBirth()), shift.date(c.relationshipStart()), c.clientLifecycle(),
                        c.verificationStatus(), c.accountTypes(), c.activeAccountCount(), c.totalInitialDeposit(),
                        SnapshotSource.DEMO_SEED, now));
        int newCampaigns = insertMissing(campaigns, fixture.campaigns(), SeedFixture.Campaign::campaignId, c -> {
            // Fail fast on a fixture the engine could not evaluate.
            CriteriaParser.parse(c.criteria());
            CriteriaParser.parseProductFit(c.productFit());
            return new Campaign(c.campaignId(), LEGAL_ENTITY, c.name(), c.description(), c.kind(), c.product(),
                    c.status(), shift.date(c.startDate()), shift.date(c.endDate()), c.attemptCap(), c.criteria(),
                    c.productFit(), BigDecimal.ZERO, SEEDED_BY, now);
        });
        int newAttempts = insertMissing(attempts, fixture.attempts(), SeedFixture.Attempt::attemptId, a -> {
            Instant occurredAt = shift.instant(a.occurredAt());
            return new ContactAttempt(a.attemptId(), a.clientId(), a.agentId(), a.campaignId(), a.direction(),
                    a.channel(), a.purpose(), a.outcome(), a.durationSec(), a.notes(), shift.instant(a.callbackAt()),
                    occurredAt, occurredAt, a.agentId(), null, null, List.of(), "seed-" + a.attemptId(),
                    AttemptSource.DEMO_SEED);
        });
        int newClosures = insertMissing(closures, fixture.closures(), SeedFixture.Closure::closureId, c ->
                new ClientClosure(c.closureId(), c.clientId(), c.reason(), c.closedBy(), shift.instant(c.closedAt()),
                        c.sourceAttemptId()));
        int newSuppressions = insertMissing(suppressions, fixture.suppressions(),
                s -> new ChannelSuppression.Id(s.clientId(), s.channel(), s.source()), s ->
                        new ChannelSuppression(new ChannelSuppression.Id(s.clientId(), s.channel(), s.source()),
                                shift.instant(s.createdAt()), shift.instant(s.expiresAt())));
        int newCallbacks = insertMissing(callbacks, fixture.callbacks(), SeedFixture.Callback::callbackId, c ->
                new ScheduledCallback(c.callbackId(), c.clientId(), c.agentId(), c.campaignId(),
                        shift.instant(c.dueAt()), c.sourceAttemptId(), c.status(), c.resolvedByAttemptId(),
                        shift.instant(c.resolvedAt())));
        entityManager.flush();
        // Campaigns were just written: drop any cached view of them.
        catalog.evict();

        // Hand off to the engine: engagement, then memberships, for every client.
        int engagementChanges = 0;
        int membershipChanges = 0;
        for (SeedFixture.Client client : fixture.clients()) {
            if (engagement.refresh(client.clientId(), now, SEEDED_BY, null).changed()) {
                engagementChanges++;
            }
            membershipChanges += membership.recomputeForClient(client.clientId(), now).size();
        }

        // Each historical campaign attempt gets the priority the client had when it was made,
        // replayed through the real scorer. The fixture itself never carries a score.
        int scored = 0;
        for (ContactAttempt attempt : attempts.findByCampaignIdIsNotNullAndPriorityScoreAtContactIsNullOrderByOccurredAt()) {
            PriorityScore score = membership.scoreAt(attempt.getClientId(), attempt.getCampaignId(),
                    attempt.getOccurredAt());
            attempt.assignPriorityAtContact(score.score(), score.tier().name());
            scored++;
        }
        return new LoadReport(clients, newCampaigns, newAttempts, newClosures, newSuppressions, newCallbacks,
                engagementChanges, membershipChanges, scored);
    }

    /** Persists the rows whose id is not already present; returns how many were new. */
    private <S, E, I> int insertMissing(JpaRepository<E, I> repository, List<S> rows, Function<S, I> id,
            Function<S, E> toEntity) {
        List<I> ids = rows.stream().map(id).toList();
        Set<I> existing = new HashSet<>();
        repository.findAllById(ids).forEach(entity -> existing.add(idOf(entity)));
        int inserted = 0;
        for (S row : rows) {
            if (!existing.contains(id.apply(row))) {
                entityManager.persist(toEntity.apply(row));
                inserted++;
            }
        }
        return inserted;
    }

    @SuppressWarnings("unchecked")
    private <I> I idOf(Object entity) {
        return (I) entityManager.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(entity);
    }

    /**
     * How many rows each table gained, how many engagement states and membership statuses
     * changed, and how many historical attempts were given their priority at contact.
     */
    public record LoadReport(int clients, int campaigns, int attempts, int closures, int suppressions, int callbacks,
            int engagementChanges, int membershipChanges, int scoredAttempts) {
    }

    /** Moves fixture dates from the anchor to today. Whole days, so times of day stay the same. */
    private record Shift(long days) {

        LocalDate date(LocalDate value) {
            return value == null ? null : value.plusDays(days);
        }

        Instant instant(Instant value) {
            return value == null ? null : value.plus(Duration.ofDays(days));
        }
    }
}

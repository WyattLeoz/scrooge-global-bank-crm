package com.scrooge.crm.engagementoutreach.integration;

import com.scrooge.crm.engagementoutreach.support.Postgres17;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.attempt.AttemptSource;
import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttempt;
import com.scrooge.crm.engagementoutreach.domain.attempt.ContactAttemptRepository;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallback;
import com.scrooge.crm.engagementoutreach.domain.attempt.ScheduledCallbackRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembership;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignMembershipRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityReason;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppression;
import com.scrooge.crm.engagementoutreach.domain.client.ChannelSuppressionRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClientClosureRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.client.SnapshotSource;
import com.scrooge.crm.engagementoutreach.domain.client.SuppressionSource;
import com.scrooge.crm.engagementoutreach.domain.client.VerificationStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementTransition;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementTransitionRepository;
import com.scrooge.crm.engagementoutreach.domain.event.DeliveryState;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEvent;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventRepository;
import com.scrooge.crm.engagementoutreach.domain.event.EventDelivery;
import com.scrooge.crm.engagementoutreach.domain.event.EventDeliveryRepository;
import com.scrooge.crm.engagementoutreach.domain.job.JobName;
import com.scrooge.crm.engagementoutreach.domain.job.JobRunStatus;
import com.scrooge.crm.engagementoutreach.domain.job.ScheduledJobRun;
import com.scrooge.crm.engagementoutreach.domain.job.ScheduledJobRunRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every entity survives a save and a reload from a cleared persistence context, and the schema's
 * check constraints reject rows the domain must never write. Each test rolls back.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class RepositoryRoundTripIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Postgres17.IMAGE);

    /** Truncated to microseconds, which is all TIMESTAMPTZ keeps. */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private ClientProfileSnapshotRepository snapshots;
    @Autowired
    private ClientClosureRepository closures;
    @Autowired
    private ChannelSuppressionRepository suppressions;
    @Autowired
    private ClientEngagementRepository engagements;
    @Autowired
    private EngagementTransitionRepository transitions;
    @Autowired
    private CampaignRepository campaigns;
    @Autowired
    private CampaignMembershipRepository memberships;
    @Autowired
    private ContactAttemptRepository attempts;
    @Autowired
    private ScheduledCallbackRepository callbacks;
    @Autowired
    private ScheduledJobRunRepository jobRuns;
    @Autowired
    private DomainEventRepository events;
    @Autowired
    private EventDeliveryRepository deliveries;

    @Nested
    class RoundTrip {

        @Test
        void clientProfileSnapshot() {
            UUID clientId = savedClient();

            ClientProfileSnapshot loaded = snapshots.findById(clientId).orElseThrow();

            assertThat(loaded.getDisplayName()).isEqualTo("Tan Wei Ling");
            assertThat(loaded.getDateOfBirth()).isEqualTo(LocalDate.of(1980, 5, 17));
            assertThat(loaded.getClientLifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
            assertThat(loaded.getVerificationStatus()).isEqualTo(VerificationStatus.APPROVED);
            assertThat(loaded.getAccountTypes()).containsExactly("Savings", "Checking");
            assertThat(loaded.getActiveAccountCount()).isEqualTo(2);
            assertThat(loaded.getTotalInitialDeposit()).isEqualByComparingTo("65000.50");
            assertThat(loaded.getSource()).isEqualTo(SnapshotSource.DEMO_SEED);
            assertThat(loaded.getSyncedAt()).isEqualTo(NOW);
        }

        @Test
        void clientClosure() {
            UUID clientId = savedClient();
            UUID closureId = UUID.randomUUID();
            closures.saveAndFlush(new ClientClosure(closureId, clientId, ClosureReason.DO_NOT_CONTACT, MAYA, NOW, null));
            entityManager.clear();

            ClientClosure loaded = closures.findById(closureId).orElseThrow();

            assertThat(loaded.getClientId()).isEqualTo(clientId);
            assertThat(loaded.getReason()).isEqualTo(ClosureReason.DO_NOT_CONTACT);
            assertThat(loaded.getClosedAt()).isEqualTo(NOW);
            assertThat(loaded.getReopenedAt()).isNull();
        }

        @Test
        void channelSuppression() {
            UUID clientId = savedClient();
            var id = new ChannelSuppression.Id(clientId, Channel.SMS, SuppressionSource.CLIENT_REQUEST);
            suppressions.saveAndFlush(new ChannelSuppression(id, NOW, NOW.plus(Duration.ofDays(90))));
            entityManager.clear();

            ChannelSuppression loaded = suppressions.findById(id).orElseThrow();

            assertThat(loaded.getId()).isEqualTo(id);
            assertThat(loaded.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(90)));
        }

        @Test
        void engagementStateGetsAVersion() {
            UUID clientId = savedClient();
            engagements.saveAndFlush(new ClientEngagement(clientId, EngagementState.QUIET, NOW, NOW.minusSeconds(60),
                    NOW.minusSeconds(60), NOW.minusSeconds(30), 0, null, NOW));
            entityManager.clear();

            ClientEngagement loaded = engagements.findById(clientId).orElseThrow();

            assertThat(loaded.getState()).isEqualTo(EngagementState.QUIET);
            assertThat(loaded.getLastAttemptAt()).isEqualTo(NOW.minusSeconds(30));
            assertThat(loaded.getCooldownUntil()).isNull();
            assertThat(loaded.getRecordVersion()).isZero();
        }

        @Test
        void engagementTransition() {
            UUID clientId = savedClient();
            UUID transitionId = UUID.randomUUID();
            transitions.saveAndFlush(new EngagementTransition(transitionId, clientId, EngagementState.ACTIVE,
                    EngagementState.QUIET, "INACTIVITY_6M", "No contact for 6 months", "system:evaluator", null, NOW));
            entityManager.clear();

            EngagementTransition loaded = transitions.findById(transitionId).orElseThrow();

            assertThat(loaded.getFromState()).isEqualTo(EngagementState.ACTIVE);
            assertThat(loaded.getToState()).isEqualTo(EngagementState.QUIET);
            assertThat(loaded.getReasonCode()).isEqualTo("INACTIVITY_6M");
        }

        @Test
        void campaignWithJsonCriteria() {
            UUID campaignId = savedCampaign();

            Campaign loaded = campaigns.findById(campaignId).orElseThrow();

            assertThat(loaded.getKind()).isEqualTo(CampaignKind.SALES);
            assertThat(loaded.getProduct()).isEqualTo(Product.FIXED_DEPOSIT);
            assertThat(loaded.getEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
            assertThat(loaded.getAttemptCap()).isEqualTo(3);
            assertThat(loaded.getCriteria()).isEqualTo(criteria());
            assertThat(loaded.getProductFit()).isEqualTo(json("[]"));
            assertThat(loaded.getControlShare()).isEqualByComparingTo("0.10");
            assertThat(loaded.getRecordVersion()).isZero();
        }

        @Test
        void campaignMembershipWithJsonReasons() {
            UUID clientId = savedClient();
            UUID campaignId = savedCampaign();
            var id = new CampaignMembership.Id(campaignId, clientId);
            List<PriorityReason> reasons = List.of(
                    new PriorityReason("PRIOR_CONVERSION", "Converted in Savings Booster Q1", 15),
                    new PriorityReason("RECENT_CONTACT", "Contacted 3 days ago", -10));
            memberships.saveAndFlush(new CampaignMembership(id, MAYA, MembershipStatus.ELIGIBLE, null, null, 85,
                    PriorityTier.HIGH, reasons, 1, NOW, NOW));
            entityManager.clear();

            CampaignMembership loaded = memberships.findById(id).orElseThrow();

            assertThat(loaded.getStatus()).isEqualTo(MembershipStatus.ELIGIBLE);
            assertThat(loaded.getPriorityScore()).isEqualTo(85);
            assertThat(loaded.getPriorityTier()).isEqualTo(PriorityTier.HIGH);
            assertThat(loaded.getReasons()).containsExactlyElementsOf(reasons);
            assertThat(loaded.getOutboundAttempts()).isEqualTo(1);
        }

        @Test
        void contactAttemptWithOverrideCodes() {
            UUID clientId = savedClient();
            UUID campaignId = savedCampaign();
            UUID attemptId = UUID.randomUUID();
            attempts.saveAndFlush(new ContactAttempt(attemptId, clientId, MAYA, campaignId, Direction.OUTBOUND,
                    Channel.PHONE, Purpose.CAMPAIGN, Outcome.INTERESTED, 240, "Wants the 12-month rate in writing",
                    null, NOW.minus(Duration.ofHours(2)), NOW, MAYA, 85, "HIGH", List.of("ROLLING_LIMIT"),
                    "key-1", AttemptSource.AGENT));
            entityManager.clear();

            ContactAttempt loaded = attempts.findById(attemptId).orElseThrow();

            assertThat(loaded.getCampaignId()).isEqualTo(campaignId);
            assertThat(loaded.getOutcome()).isEqualTo(Outcome.INTERESTED);
            assertThat(loaded.getDurationSec()).isEqualTo(240);
            assertThat(loaded.getOccurredAt()).isEqualTo(NOW.minus(Duration.ofHours(2)));
            assertThat(loaded.getPriorityScoreAtContact()).isEqualTo(85);
            assertThat(loaded.getRuleOverrideCodes()).containsExactly("ROLLING_LIMIT");
            assertThat(loaded.getSource()).isEqualTo(AttemptSource.AGENT);
        }

        @Test
        void scheduledCallback() {
            UUID clientId = savedClient();
            UUID attemptId = savedCallbackAttempt(clientId);
            UUID callbackId = UUID.randomUUID();
            callbacks.saveAndFlush(new ScheduledCallback(callbackId, clientId, MAYA, null,
                    NOW.plus(Duration.ofDays(1)), attemptId, CallbackStatus.OPEN));
            entityManager.clear();

            ScheduledCallback loaded = callbacks.findById(callbackId).orElseThrow();

            assertThat(loaded.getSourceAttemptId()).isEqualTo(attemptId);
            assertThat(loaded.getStatus()).isEqualTo(CallbackStatus.OPEN);
            assertThat(loaded.getDueAt()).isEqualTo(NOW.plus(Duration.ofDays(1)));
        }

        @Test
        void scheduledJobRun() {
            UUID runId = UUID.randomUUID();
            jobRuns.saveAndFlush(new ScheduledJobRun(runId, JobName.NIGHTLY_EVALUATION, NOW));
            entityManager.clear();

            ScheduledJobRun loaded = jobRuns.findById(runId).orElseThrow();

            assertThat(loaded.getJobName()).isEqualTo(JobName.NIGHTLY_EVALUATION);
            assertThat(loaded.getStatus()).isEqualTo(JobRunStatus.RUNNING);
            assertThat(loaded.getHeartbeatAt()).isEqualTo(NOW);
            assertThat(loaded.getProcessedCount()).isZero();
        }

        @Test
        void domainEventAndDelivery() {
            UUID clientId = savedClient();
            UUID eventId = UUID.randomUUID();
            JsonNode payload = json("{\"attemptId\":\"" + UUID.randomUUID() + "\",\"outcome\":\"INTERESTED\"}");
            events.saveAndFlush(new DomainEvent(eventId, "ATTEMPT_LOGGED", 1, clientId, MAYA, "corr-1", NOW, payload));
            var deliveryId = new EventDelivery.Id(eventId, "SHARED_AUDIT");
            deliveries.saveAndFlush(new EventDelivery(deliveryId, NOW));
            entityManager.clear();

            DomainEvent event = events.findById(eventId).orElseThrow();
            EventDelivery delivery = deliveries.findById(deliveryId).orElseThrow();

            assertThat(event.getEventType()).isEqualTo("ATTEMPT_LOGGED");
            assertThat(event.getEventVersion()).isEqualTo(1);
            assertThat(event.getPayload()).isEqualTo(payload);
            assertThat(delivery.getState()).isEqualTo(DeliveryState.PENDING);
            assertThat(delivery.getAttempts()).isZero();
        }
    }

    @Nested
    class CheckConstraints {

        @Test
        void callbackOutcomeNeedsCallbackTime() {
            UUID clientId = savedClient();

            assertRejected(() -> attempts.saveAndFlush(attempt(clientId, null, Direction.OUTBOUND, Channel.PHONE,
                    Purpose.RELATIONSHIP, Outcome.CALLBACK_REQUESTED, null)), "ck_attempt_callback");
        }

        @Test
        void branchVisitCannotBeNoAnswer() {
            UUID clientId = savedClient();

            assertRejected(() -> attempts.saveAndFlush(attempt(clientId, null, Direction.OUTBOUND, Channel.BRANCH,
                    Purpose.RELATIONSHIP, Outcome.NO_ANSWER, null)), "ck_attempt_branch");
        }

        @Test
        void inboundContactCannotBeNoAnswer() {
            UUID clientId = savedClient();

            assertRejected(() -> attempts.saveAndFlush(attempt(clientId, null, Direction.INBOUND, Channel.PHONE,
                    Purpose.SERVICE, Outcome.NO_ANSWER, null)), "ck_attempt_inbound");
        }

        @Test
        void serviceContactCannotBelongToACampaign() {
            UUID clientId = savedClient();
            UUID campaignId = savedCampaign();

            assertRejected(() -> attempts.saveAndFlush(attempt(clientId, campaignId, Direction.INBOUND, Channel.PHONE,
                    Purpose.SERVICE, Outcome.CONNECTED, null)), "ck_attempt_service");
        }

        @Test
        void campaignContactNeedsACampaign() {
            UUID clientId = savedClient();

            assertRejected(() -> attempts.saveAndFlush(attempt(clientId, null, Direction.OUTBOUND, Channel.PHONE,
                    Purpose.CAMPAIGN, Outcome.CONNECTED, null)), "ck_attempt_campaign");
        }

        @Test
        void clientHasAtMostOneOpenClosure() {
            UUID clientId = savedClient();
            closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId, ClosureReason.DECEASED, MAYA, NOW, null));

            assertRejected(() -> closures.saveAndFlush(new ClientClosure(UUID.randomUUID(), clientId,
                    ClosureReason.DO_NOT_CONTACT, MAYA, NOW, null)), "uq_closure_open");
        }

        @Test
        void salesCampaignNeedsAProduct() {
            assertRejected(() -> campaigns.saveAndFlush(new Campaign(UUID.randomUUID(), "sg", "No product", null,
                    CampaignKind.SALES, null, CampaignStatus.DRAFT, LocalDate.of(2026, 10, 1),
                    LocalDate.of(2026, 12, 31), 3, criteria(), json("[]"), BigDecimal.ZERO, MAYA, NOW)),
                    "ck_campaign_product");
        }
    }

    private static void assertRejected(Runnable save, String constraint) {
        assertThatThrownBy(save::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().hasMessageContaining(constraint);
    }

    private UUID savedClient() {
        UUID clientId = UUID.randomUUID();
        snapshots.saveAndFlush(new ClientProfileSnapshot(clientId, "sg", MAYA, "Tan Wei Ling",
                LocalDate.of(1980, 5, 17), LocalDate.of(2019, 3, 1), ClientLifecycle.ACTIVE,
                VerificationStatus.APPROVED, List.of("Savings", "Checking"), 2, new BigDecimal("65000.50"),
                SnapshotSource.DEMO_SEED, NOW));
        entityManager.clear();
        return clientId;
    }

    private UUID savedCampaign() {
        UUID campaignId = UUID.randomUUID();
        campaigns.saveAndFlush(new Campaign(campaignId, "sg", "12-month Fixed Deposit Promo", null,
                CampaignKind.SALES, Product.FIXED_DEPOSIT, CampaignStatus.ACTIVE, LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 12, 31), 3, criteria(), json("[]"), new BigDecimal("0.10"), MAYA, NOW));
        entityManager.clear();
        return campaignId;
    }

    private UUID savedCallbackAttempt(UUID clientId) {
        ContactAttempt attempt = attempt(clientId, null, Direction.OUTBOUND, Channel.PHONE, Purpose.RELATIONSHIP,
                Outcome.CALLBACK_REQUESTED, NOW.plus(Duration.ofDays(1)));
        attempts.saveAndFlush(attempt);
        return attempt.getAttemptId();
    }

    private static ContactAttempt attempt(UUID clientId, UUID campaignId, Direction direction, Channel channel,
            Purpose purpose, Outcome outcome, Instant callbackAt) {
        return new ContactAttempt(UUID.randomUUID(), clientId, MAYA, campaignId, direction, channel, purpose, outcome,
                null, null, callbackAt, NOW, NOW, MAYA, null, null, List.of(), UUID.randomUUID().toString(),
                AttemptSource.AGENT);
    }

    private static JsonNode criteria() {
        return json("{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":25}]}");
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}

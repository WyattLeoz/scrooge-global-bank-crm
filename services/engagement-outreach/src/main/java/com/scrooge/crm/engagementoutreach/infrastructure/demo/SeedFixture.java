package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.attempt.CallbackStatus;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.client.SuppressionSource;
import com.scrooge.crm.engagementoutreach.domain.client.VerificationStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * The shape of {@code seed/outreach-demo.json} (spec §13.5), written by
 * {@code seed-tools/generate_seed.py}. Facts only: no states, memberships or scores, except the
 * {@code expectations} the tests assert after loading. Dates are as of {@code anchor}; the
 * loader shifts them to today.
 */
public record SeedFixture(
        LocalDate anchor,
        String generatedBy,
        List<Agent> agents,
        List<Client> clients,
        List<Campaign> campaigns,
        List<Attempt> attempts,
        List<Closure> closures,
        List<Suppression> suppressions,
        List<Callback> callbacks,
        List<Expectation> expectations) {

    public static final String LOCATION = "seed/outreach-demo.json";

    public record Agent(String agentId, String name) {
    }

    /** {@code story} names a spec §13.3 client; null for generated ones. */
    public record Client(
            UUID clientId, String owningAgentId, String displayName, LocalDate dateOfBirth, LocalDate relationshipStart,
            ClientLifecycle clientLifecycle, VerificationStatus verificationStatus, List<String> accountTypes,
            int activeAccountCount, BigDecimal totalInitialDeposit, String story) {
    }

    public record Campaign(
            UUID campaignId, String name, String description, CampaignKind kind, Product product, CampaignStatus status,
            LocalDate startDate, LocalDate endDate, int attemptCap, JsonNode criteria, JsonNode productFit) {
    }

    public record Attempt(
            UUID attemptId, UUID clientId, String agentId, UUID campaignId, Direction direction, Channel channel,
            Purpose purpose, Outcome outcome, Instant occurredAt, Instant callbackAt, Integer durationSec,
            String notes) {
    }

    public record Closure(
            UUID closureId, UUID clientId, ClosureReason reason, String closedBy, Instant closedAt,
            UUID sourceAttemptId) {
    }

    public record Suppression(
            UUID clientId, Channel channel, SuppressionSource source, Instant createdAt, Instant expiresAt) {
    }

    public record Callback(
            UUID callbackId, UUID clientId, String agentId, UUID campaignId, Instant dueAt, UUID sourceAttemptId,
            CallbackStatus status, UUID resolvedByAttemptId, Instant resolvedAt) {
    }

    /**
     * What the engine must derive for one client. {@code memberships} and {@code scores} are
     * keyed by campaign name and listed for story clients only.
     */
    public record Expectation(
            UUID clientId, String story, EngagementState state, int failedAttemptsSinceDormant,
            Map<String, MembershipStatus> memberships, Map<String, Integer> scores) {
    }
}

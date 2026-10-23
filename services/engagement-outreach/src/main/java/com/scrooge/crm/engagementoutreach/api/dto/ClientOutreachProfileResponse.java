package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.MembershipStatus;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.client.VerificationStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagement;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.membership.NextAction;
import com.scrooge.crm.engagementoutreach.domain.profile.ClientProfile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** {@code GET /clients/{clientId}} (spec §10). Contact details are Client Management's, not here. */
public record ClientOutreachProfileResponse(
        Client client,
        Engagement engagement,
        List<ChannelResponse> channels,
        Limits limits,
        OpenCallback openCallback,
        List<CampaignMembershipResponse> campaigns,
        NextAction nextBestAction) {

    public record Client(UUID clientId, String displayName, int ageYears, String ageBand, LocalDate relationshipStart,
            long tenureMonths, List<String> accountTypes, int activeAccountCount, DepositBand depositBand,
            ClientLifecycle clientLifecycle, VerificationStatus verificationStatus, Instant snapshotSyncedAt) {
    }

    public record Engagement(EngagementState state, Instant stateSince, Instant lastActivityAt,
            Instant lastSuccessfulContactAt, Instant lastAttemptAt, int failedAttemptsSinceDormant,
            int unreachableAfter, Instant cooldownUntil, Closure closure) {
    }

    public record Closure(UUID closureId, ClosureReason reason, Instant closedAt) {
    }

    public record ChannelResponse(Channel channel, boolean allowed, String reason) {
    }

    /** {@code outboundInWindow} counts outbound attempts in the last {@code rollingWindowDays}. */
    public record Limits(int outboundInWindow, int rollingLimit, int rollingWindowDays, boolean contactedToday,
            Instant nextAllowedAt) {
    }

    public record OpenCallback(UUID callbackId, Instant dueAt, boolean overdue, UUID campaignId, String campaignName) {
    }

    public record CampaignMembershipResponse(UUID campaignId, String name, CampaignKind kind, MembershipStatus status,
            String statusReason, Instant availableFrom, int attemptsUsed, int attemptCap, PriorityResponse priority) {
    }

    public static ClientOutreachProfileResponse from(ClientProfile profile) {
        var s = profile.client();
        ClientEngagement e = profile.engagement();
        ClientProfile.Closure closure = profile.closure();
        ClientProfile.OpenCallback callback = profile.openCallback();
        ClientProfile.Limits limits = profile.limits();
        return new ClientOutreachProfileResponse(
                new Client(s.getClientId(), s.getDisplayName(), profile.ageYears(), profile.ageBand(),
                        s.getRelationshipStart(), profile.tenureMonths(), s.getAccountTypes(), s.getActiveAccountCount(),
                        profile.depositBand(), s.getClientLifecycle(), s.getVerificationStatus(), s.getSyncedAt()),
                new Engagement(e.getState(), e.getStateSince(), e.getLastActivityAt(), e.getLastSuccessfulContactAt(),
                        e.getLastAttemptAt(), e.getFailedAttemptsSinceDormant(), profile.unreachableAfter(),
                        e.getCooldownUntil(),
                        closure == null ? null : new Closure(closure.closureId(), closure.reason(), closure.closedAt())),
                profile.channels().stream().map(c -> new ChannelResponse(c.channel(), c.allowed(), c.reason())).toList(),
                new Limits(limits.outboundLastWindow(), limits.rollingLimit(), limits.rollingWindowDays(),
                        limits.contactedToday(), limits.nextAllowedAt()),
                callback == null ? null : new OpenCallback(callback.callbackId(), callback.dueAt(), callback.overdue(),
                        callback.campaignId(), callback.campaignName()),
                profile.campaigns().stream().map(standing -> {
                    var campaign = standing.campaign();
                    var m = standing.membership();
                    return new CampaignMembershipResponse(campaign.getCampaignId(), campaign.getName(),
                            campaign.getKind(), m.getStatus(), m.getStatusReason(), m.getAvailableFrom(),
                            m.getOutboundAttempts(), campaign.getAttemptCap(),
                            PriorityResponse.of(m.getPriorityScore(), m.getPriorityTier(), m.getReasons()));
                }).toList(),
                profile.nextBestAction());
    }
}

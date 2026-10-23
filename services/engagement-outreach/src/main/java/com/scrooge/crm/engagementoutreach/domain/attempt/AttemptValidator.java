package com.scrooge.crm.engagementoutreach.domain.attempt;

import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignStatus;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The field rules for logging an attempt (spec §9 "Validation"). Pure: everything it needs is an
 * argument. These are about whether the request makes sense; the contact rules (may this
 * contact happen?) are {@code ContactRules}.
 */
public final class AttemptValidator {

    private final LoggingSettings logging;
    private final BusinessCalendar calendar;

    public AttemptValidator(LoggingSettings logging, BusinessCalendar calendar) {
        this.logging = Objects.requireNonNull(logging, "logging");
        this.calendar = Objects.requireNonNull(calendar, "calendar");
    }

    /**
     * @param occurredAt the request's time, already defaulted to now
     * @param campaign the named campaign, or null if none was named or it does not exist
     * @param clientInCampaign the client has a membership row for the named campaign
     */
    public List<FieldViolation> validate(LogAttemptCommand command, Instant occurredAt, Instant now,
            LocalDate relationshipStart, Campaign campaign, boolean clientInCampaign) {
        List<FieldViolation> violations = new ArrayList<>();
        checkTime(occurredAt, now, relationshipStart, violations);
        OutcomeChannelPolicy.violation(command.direction(), command.channel(), command.outcome())
                .ifPresent(message -> violations.add(new FieldViolation("outcome", message)));
        checkCampaign(command, occurredAt, campaign, clientInCampaign, violations);
        checkCallback(command, now, violations);
        return violations;
    }

    private void checkTime(Instant occurredAt, Instant now, LocalDate relationshipStart,
            List<FieldViolation> violations) {
        if (occurredAt.isAfter(now.plus(Duration.ofMinutes(logging.futureSkewMinutes())))) {
            violations.add(new FieldViolation("occurredAt", "Cannot be in the future"));
        } else if (occurredAt.isBefore(now.minus(Duration.ofDays(logging.maxBackdateDays())))) {
            violations.add(new FieldViolation("occurredAt",
                    "Can be at most " + logging.maxBackdateDays() + " days in the past"));
        } else if (occurredAt.isBefore(calendar.startOf(relationshipStart))) {
            violations.add(new FieldViolation("occurredAt", "Cannot be before the client relationship started"));
        }
    }

    private void checkCampaign(LogAttemptCommand command, Instant occurredAt, Campaign campaign,
            boolean clientInCampaign, List<FieldViolation> violations) {
        Purpose purpose = command.purpose();
        if (command.campaignId() == null) {
            if (purpose == Purpose.CAMPAIGN) {
                violations.add(new FieldViolation("campaignId", "A campaign contact needs a campaign"));
            }
            return;
        }
        if (purpose == Purpose.SERVICE) {
            violations.add(new FieldViolation("campaignId", "A service contact cannot belong to a campaign"));
            return;
        }
        if (campaign == null) {
            violations.add(new FieldViolation("campaignId", "Unknown campaign"));
            return;
        }
        if (purpose == Purpose.CAMPAIGN && campaign.getKind() != CampaignKind.SALES) {
            violations.add(new FieldViolation("campaignId", "A campaign contact must name a sales campaign"));
        } else if (purpose == Purpose.RELATIONSHIP && campaign.getKind() != CampaignKind.LIFECYCLE) {
            violations.add(new FieldViolation("campaignId", "A relationship contact can only name a lifecycle campaign"));
        }
        if (!runningOn(campaign, calendar.dateOf(occurredAt))) {
            violations.add(new FieldViolation("campaignId", "The campaign was not running on that date"));
        } else if (!clientInCampaign) {
            violations.add(new FieldViolation("campaignId", "The client is not in this campaign"));
        }
    }

    private void checkCallback(LogAttemptCommand command, Instant now, List<FieldViolation> violations) {
        Instant callbackAt = command.callbackAt();
        if (command.outcome() != Outcome.CALLBACK_REQUESTED) {
            if (callbackAt != null) {
                violations.add(new FieldViolation("callbackAt", "Only a callback request has a callback time"));
            }
            return;
        }
        if (callbackAt == null) {
            violations.add(new FieldViolation("callbackAt", "A callback request needs a callback time"));
        } else if (!callbackAt.isAfter(now)) {
            violations.add(new FieldViolation("callbackAt", "Must be in the future"));
        } else if (callbackAt.isAfter(now.plus(Duration.ofDays(logging.maxCallbackDays())))) {
            violations.add(new FieldViolation("callbackAt",
                    "Can be at most " + logging.maxCallbackDays() + " days ahead"));
        }
    }

    /**
     * ACTIVE now and within its dates on that day. Campaign status history is not kept, so a
     * log for a campaign that has since been paused or ended is refused.
     */
    private static boolean runningOn(Campaign campaign, LocalDate day) {
        return campaign.getStatus() == CampaignStatus.ACTIVE
                && !campaign.getStartDate().isAfter(day)
                && (campaign.getEndDate() == null || !campaign.getEndDate().isBefore(day));
    }
}

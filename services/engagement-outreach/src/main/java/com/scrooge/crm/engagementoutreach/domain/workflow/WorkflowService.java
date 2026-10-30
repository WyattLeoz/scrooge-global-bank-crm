package com.scrooge.crm.engagementoutreach.domain.workflow;

import com.scrooge.crm.engagementoutreach.domain.access.ForbiddenOperationException;
import com.scrooge.crm.engagementoutreach.domain.campaign.Campaign;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignKind;
import com.scrooge.crm.engagementoutreach.domain.campaign.CampaignRepository;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Configuration only: Admins manage shared templates, Agents manage their own workflows. */
@Service
@Transactional
public class WorkflowService {
    private final WorkflowStore store;
    private final CampaignRepository campaigns;
    private final BusinessCalendar calendar;
    private final DomainEventPublisher events;
    private final java.time.Clock clock;

    public WorkflowService(
            WorkflowStore store,
            CampaignRepository campaigns,
            BusinessCalendar calendar,
            DomainEventPublisher events,
            java.time.Clock clock) {
        this.store = store;
        this.campaigns = campaigns;
        this.calendar = calendar;
        this.events = events;
        this.clock = clock;
    }

    public List<WorkflowStore.Workflow> list(String caller, boolean admin) {
        if (admin) return store.list(WorkflowStore.SHARED);
        return java.util.stream.Stream.concat(
                        store.list(caller).stream(), store.list(WorkflowStore.SHARED).stream())
                .toList();
    }

    public WorkflowStore.Workflow require(String caller, boolean admin, UUID id, boolean lock) {
        var w = store.get(id, lock);
        if (!w.owner().equals(admin ? WorkflowStore.SHARED : caller))
            throw new ForbiddenOperationException("Workflow is outside your scope");
        return w;
    }

    public Campaign campaign(UUID id) {
        if (id == null)
            throw WorkflowDefinition.invalid("campaignId", "Choose an existing lifecycle campaign");
        var campaign =
                campaigns
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        WorkflowDefinition.invalid(
                                                "campaignId", "Campaign not found"));
        if (campaign.getKind() != CampaignKind.LIFECYCLE)
            throw WorkflowDefinition.invalid(
                    "campaignId", "Use an existing lifecycle campaign for Check-in");
        return campaign;
    }

    public WorkflowStore.Workflow save(
            String caller,
            boolean admin,
            UUID id,
            UUID campaignId,
            WorkflowDefinition draft,
            long revision) {
        if (revision < 0)
            throw WorkflowDefinition.invalid("revision", "Revision must be nonnegative");
        campaign(campaignId);
        draft.validate();
        if (revision != 0) require(caller, admin, id, true);
        var saved =
                store.save(id, campaignId, admin ? WorkflowStore.SHARED : caller, draft, revision);
        audit(caller, id, "DRAFT_SAVED");
        return saved;
    }

    public WorkflowStore.Workflow publish(String caller, boolean admin, UUID id, long revision) {
        var w = require(caller, admin, id, true);
        if (revision != w.revision())
            throw WorkflowDefinition.invalid("revision", "Draft changed; reload before publishing");
        if (w.stopped())
            throw WorkflowDefinition.invalid(
                    "workflow",
                    "Emergency-stopped workflows cannot be restarted; create a separately reviewed"
                        + " campaign");
        campaign(w.campaignId());
        store.publish(id, calendar.now());
        audit(caller, id, "PUBLISHED");
        return store.get(id, false);
    }

    public WorkflowStore.Workflow control(
            String caller, boolean admin, UUID id, boolean pause, boolean stop) {
        var w = require(caller, admin, id, true);
        boolean stopped = stop || w.stopped();
        store.control(id, pause || stopped, stopped);
        audit(caller, id, stopped ? "EMERGENCY_STOPPED" : pause ? "PAUSED" : "RESUMED");
        return store.get(id, false);
    }

    public java.time.Instant advanceDemoClock(int days) {
        if (!(clock instanceof WorkflowDemoClock demo))
            throw WorkflowDefinition.invalid("clock", "Demo clock is disabled");
        return demo.advance(days);
    }

    private void audit(String caller, UUID id, String action) {
        events.publish(
                EventType.WORKFLOW_CHANGED,
                null,
                caller,
                Map.of("workflowId", id, "action", action));
    }
}

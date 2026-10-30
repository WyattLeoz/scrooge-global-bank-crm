package com.scrooge.crm.engagementoutreach.domain.workflow;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.attempt.*;
import com.scrooge.crm.engagementoutreach.domain.campaign.*;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaEvaluator;
import com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParser;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import com.scrooge.crm.engagementoutreach.domain.engagement.ClientEngagementRepository;
import com.scrooge.crm.engagementoutreach.domain.event.DomainEventPublisher;
import com.scrooge.crm.engagementoutreach.domain.event.EventType;
import com.scrooge.crm.engagementoutreach.domain.membership.ClientContextLoader;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.CampaignFacts;
import com.scrooge.crm.engagementoutreach.domain.rules.ContactRules;
import com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowStore.Run;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One transaction per workflow tick. Durable SQL state, workflow then client locks on all paths.
 */
@Service
@PublishedOperation
@Transactional
public class WorkflowExecutionService {
    private final WorkflowService workflows;
    private final WorkflowStore store;
    private final ClientProfileSnapshotRepository clients;
    private final ClientAccessService access;
    private final ClientEngagementRepository engagements;
    private final ClientContextLoader contexts;
    private final ContactRules rules;
    private final AttemptLoggingService attempts;
    private final BusinessCalendar clock;
    private final DomainEventPublisher events;
    private final EmailDeliveryPort delivery;

    public WorkflowExecutionService(
            WorkflowService workflows,
            WorkflowStore store,
            ClientProfileSnapshotRepository clients,
            ClientAccessService access,
            ClientEngagementRepository engagements,
            ClientContextLoader contexts,
            ContactRules rules,
            AttemptLoggingService attempts,
            BusinessCalendar clock,
            DomainEventPublisher events,
            EmailDeliveryPort delivery) {
        this.workflows = workflows;
        this.store = store;
        this.clients = clients;
        this.access = access;
        this.engagements = engagements;
        this.contexts = contexts;
        this.rules = rules;
        this.attempts = attempts;
        this.clock = clock;
        this.events = events;
        this.delivery = delivery;
    }

    public record Audience(
            UUID clientId,
            String name,
            boolean included,
            List<String> reasons,
            String subject,
            String body,
            List<EmailSample> emails) {}

    public record EmailSample(String stepId, String name, String subject, String body) {}

    /** No saves, locks, model calls or deliveries. Snapshot-authorized own-client preview only. */
    @Transactional(readOnly = true)
    public List<Audience> preview(String agent, UUID campaignId, WorkflowDefinition definition) {
        definition.validate();
        var campaign = workflows.campaign(campaignId);
        return clients.findByOwningAgentId(agent).stream()
                .map(
                        client -> {
                            var c = contexts.load(client.getClientId(), clock.now());
                            var reasons = reasons(c, campaign, definition, Channel.EMAIL, true);
                            return new Audience(
                                    client.getClientId(),
                                    client.getDisplayName(),
                                    reasons.isEmpty(),
                                    reasons.isEmpty()
                                            ? List.of(
                                                    "Meets audience and current email contact"
                                                            + " rules")
                                            : reasons,
                                    definition.render(
                                            definition.firstEmail().subject(),
                                            client.getDisplayName(),
                                            "your relationship manager"),
                                    definition.render(
                                            definition.firstEmail().body(),
                                            client.getDisplayName(),
                                            "your relationship manager"),
                                    definition.effectiveSteps().stream()
                                            .filter(
                                                    s ->
                                                            s.type()
                                                                    == WorkflowDefinition.StepType
                                                                            .EMAIL)
                                            .map(
                                                    s ->
                                                            new EmailSample(
                                                                    s.id(),
                                                                    s.name(),
                                                                    definition.render(
                                                                            s.email().subject(),
                                                                            client.getDisplayName(),
                                                                            "your relationship"
                                                                                + " manager"),
                                                                    definition.render(
                                                                            s.email().body(),
                                                                            client.getDisplayName(),
                                                                            "your relationship"
                                                                                + " manager")))
                                            .toList());
                        })
                .toList();
    }

    public List<Run> history(String agent, UUID id) {
        workflows.require(agent, false, id, false);
        var owned =
                clients.findByOwningAgentId(agent).stream()
                        .filter(
                                c ->
                                        c.getClientLifecycle()
                                                != com.scrooge.crm.engagementoutreach.domain.client
                                                        .ClientLifecycle.DELETED)
                        .map(c -> c.getClientId())
                        .collect(java.util.stream.Collectors.toSet());
        var names =
                clients.findByOwningAgentId(agent).stream()
                        .collect(
                                java.util.stream.Collectors.toMap(
                                        c -> c.getClientId(), c -> c.getDisplayName()));
        return store.runs(id).stream()
                .filter(r -> owned.contains(r.clientId()))
                .map(
                        r ->
                                evolve(
                                        r,
                                        r.state(),
                                        r.messageStatus(),
                                        r.sentAt(),
                                        r.dueAt(),
                                        r.responseAttemptId(),
                                        r.taskStatus(),
                                        r.nextStep(),
                                        r.progress(),
                                        names.get(r.clientId()),
                                        r.subject(),
                                        r.body()))
                .toList();
    }

    public List<Run> tick(String agent, UUID id) {
        var w = workflows.require(agent, false, id, true);
        var campaign = workflows.campaign(w.campaignId());
        Instant now = clock.now();
        // Retired campaigns and emergency stop cancel; pause freezes work without shifting
        // deadlines.
        if (w.stopped() || campaign.getStatus() == CampaignStatus.ENDED) {
            for (Run r : store.runs(id))
                if (active(r))
                    store.update(
                            change(
                                    r,
                                    "CANCELLED",
                                    r.messageStatus(),
                                    r.sentAt(),
                                    r.dueAt(),
                                    r.responseAttemptId(),
                                    "CANCELLED"));
            return history(agent, id);
        }
        if (w.paused()
                || campaign.getStatus() != CampaignStatus.ACTIVE
                || w.publishedVersion() == null) return history(agent, id);
        var definition = store.version(w.publishedVersion()).definition();
        for (var client :
                clients.findByOwningAgentId(agent).stream()
                        .sorted(java.util.Comparator.comparing(c -> c.getClientId()))
                        .toList()) {
            if (!lock(agent, client.getClientId())) continue;
            var c = contexts.load(client.getClientId(), now);
            if (reasons(c, campaign, definition, Channel.EMAIL, true).isEmpty()) {
                String occasion = occasion(c);
                var run =
                        new Run(
                                UUID.randomUUID(),
                                id,
                                w.publishedVersion(),
                                campaign.getCampaignId(),
                                client.getClientId(),
                                agent,
                                occasion,
                                "QUEUED",
                                "QUEUED",
                                null,
                                null,
                                now.plus(Duration.ofDays(45)),
                                definition.render(
                                        definition.firstEmail().subject(),
                                        client.getDisplayName(),
                                        "your relationship manager"),
                                definition.render(
                                        definition.firstEmail().body(),
                                        client.getDisplayName(),
                                        "your relationship manager"),
                                null,
                                "NONE");
                if (definition.schemaVersion() == 2) {
                    var progress = new ArrayList<WorkflowStore.StepProgress>();
                    for (var step : definition.steps())
                        progress.add(
                                new WorkflowStore.StepProgress(
                                        step.id(),
                                        step.type().name(),
                                        step.name(),
                                        step.type() == WorkflowDefinition.StepType.ELIGIBILITY
                                                ? "COMPLETED"
                                                : "PENDING",
                                        step.type() == WorkflowDefinition.StepType.ELIGIBILITY
                                                ? now
                                                : null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null));
                    run =
                            evolve(
                                    run,
                                    "QUEUED",
                                    "QUEUED",
                                    null,
                                    null,
                                    null,
                                    "NONE",
                                    1,
                                    progress,
                                    client.getDisplayName(),
                                    run.subject(),
                                    run.body());
                }
                if (store.insert(run)) audit(agent, run, "ENROLLED");
            }
        }
        for (Run r : store.runs(id)) {
            if (!active(r)) continue;
            // Revoked ownership/deletion cancels locally; dependency unavailability rolls back the
            // tick.
            var snapshot = clients.findById(r.clientId()).orElse(null);
            if (snapshot == null || !agent.equals(snapshot.getOwningAgentId())) {
                cancel(agent, r, "OWNERSHIP_CHANGED");
                continue;
            }
            if (!lock(agent, r.clientId())) {
                cancel(agent, r, "OWNERSHIP_REVOKED");
                continue;
            }
            var c = contexts.load(r.clientId(), now);
            var d = store.version(r.versionId()).definition();
            if (!now.isBefore(r.expiresAt())) {
                cancel(agent, r, "EXPIRED");
                continue;
            }
            // Any recorded successful contact since this occasion stops future work, including an
            // unlinked reply.
            if (!occasion(c).equals(r.occasion())) {
                cancel(agent, r, "CONTACT_RECORDED");
                continue;
            }
            if (d.schemaVersion() == 2) {
                processVisual(agent, r, c, campaign, d, now);
                continue;
            }
            var blocked =
                    reasons(
                            c,
                            campaign,
                            d,
                            "QUEUED".equals(r.state()) ? Channel.EMAIL : Channel.PHONE,
                            true);
            if (!blocked.isEmpty()) {
                // Permanent restrictions cancel; transient contact limits hold until expiry.
                if (!c.context().activeAndVerified()
                        || c.context().openClosureAt() != null
                        || c.context().suppressedChannels().contains(Channel.EMAIL)
                        || c.context().suppressedChannels().contains(Channel.PHONE)
                        || !CriteriaEvaluator.matches(
                                CriteriaParser.parse(campaign.getCriteria()), c.attributes()))
                    cancel(agent, r, "INELIGIBLE");
                continue;
            }
            if ("QUEUED".equals(r.state())) {
                // Local capture and limit reservation commit atomically. Never calls a remote email
                // service.
                var receipt =
                        delivery.send(
                                new EmailDeliveryPort.Message(
                                        r.id(), null, null, null, r.subject(), r.body()));
                if (receipt.status() != EmailDeliveryPort.Status.CAPTURED)
                    throw new IllegalStateException(
                            "Only transactional capture is enabled for this runner");
                var sent =
                        change(
                                r,
                                "WAITING",
                                receipt.status().name(),
                                now,
                                d.dueAfter(now, clock.zone()),
                                null,
                                "NONE");
                store.update(sent);
                audit(agent, sent, "EMAIL_CAPTURED");
            } else if (!now.isBefore(r.dueAt()) && "WAITING".equals(r.state())) {
                var task =
                        change(
                                r,
                                "TASK_OPEN",
                                r.messageStatus(),
                                r.sentAt(),
                                r.dueAt(),
                                null,
                                "OPEN");
                store.update(task);
                audit(agent, task, "FOLLOW_UP_CREATED");
            }
        }
        return history(agent, id);
    }

    /**
     * Manual response is an ordinary inbound Connected attempt with all existing domain effects.
     */
    public Run respond(String agent, UUID workflowId, UUID runId) {
        workflows.require(agent, false, workflowId, true);
        var r =
                store.runs(workflowId).stream()
                        .filter(x -> x.id().equals(runId))
                        .findFirst()
                        .orElseThrow(() -> WorkflowDefinition.invalid("runId", "Run not found"));
        if (!lock(agent, r.clientId()))
            throw new com.scrooge.crm.engagementoutreach.domain.access.ClientNotFoundException(
                    r.clientId());
        if (r.responseAttemptId() != null) return r;
        if (r.sentAt() == null)
            throw WorkflowDefinition.invalid("runId", "No message has been captured or accepted");
        var logged =
                attempts.log(
                        agent,
                        r.clientId(),
                        new LogAttemptCommand(
                                Direction.INBOUND,
                                Channel.EMAIL,
                                Purpose.RELATIONSHIP,
                                null,
                                Outcome.CONNECTED,
                                null,
                                null,
                                null,
                                null,
                                Set.of()),
                        "workflow-response:" + runId);
        var updated =
                change(
                        r,
                        "RESPONDED",
                        r.messageStatus(),
                        r.sentAt(),
                        r.dueAt(),
                        logged.result().attempt().attemptId(),
                        "CANCELLED");
        var responseProgress =
                updated.progress().stream()
                        .map(
                                p ->
                                        p.responseAttemptId() != null
                                                ? new WorkflowStore.StepProgress(
                                                        p.stepId(),
                                                        p.type(),
                                                        p.name(),
                                                        p.status(),
                                                        clock.now(),
                                                        p.dueAt(),
                                                        p.messageId(),
                                                        p.subject(),
                                                        p.body(),
                                                        p.responseAttemptId())
                                                : p)
                        .toList();
        updated =
                evolve(
                        updated,
                        updated.state(),
                        updated.messageStatus(),
                        updated.sentAt(),
                        updated.dueAt(),
                        updated.responseAttemptId(),
                        updated.taskStatus(),
                        updated.nextStep(),
                        responseProgress,
                        updated.clientName(),
                        updated.subject(),
                        updated.body());
        store.update(updated);
        audit(agent, updated, "RESPONSE_RECORDED");
        return updated;
    }

    private void processVisual(
            String agent,
            Run start,
            ClientContextLoader.ClientContext context,
            Campaign campaign,
            WorkflowDefinition definition,
            Instant now) {
        Run run = start;
        if (!context.context().activeAndVerified()
                || context.context().openClosureAt() != null
                || context.context().suppressedChannels().contains(Channel.EMAIL)
                || !CriteriaEvaluator.matches(
                        CriteriaParser.parse(campaign.getCriteria()), context.attributes())) {
            cancel(agent, run, "INELIGIBLE");
            return;
        }
        for (int budget = 0; budget < 7 && run.nextStep() < definition.steps().size(); budget++) {
            int cursor = run.nextStep();
            var step = definition.steps().get(cursor);
            var progress = new ArrayList<>(run.progress());
            if (step.type() == WorkflowDefinition.StepType.END) {
                progress.set(
                        cursor,
                        new WorkflowStore.StepProgress(
                                step.id(),
                                step.type().name(),
                                step.name(),
                                "COMPLETED",
                                now,
                                null,
                                null,
                                null,
                                null,
                                null));
                run =
                        evolve(
                                run,
                                "OPEN".equals(run.taskStatus()) ? "TASK_OPEN" : "COMPLETED",
                                run.messageStatus(),
                                run.sentAt(),
                                run.dueAt(),
                                null,
                                run.taskStatus(),
                                cursor + 1,
                                progress,
                                run.clientName(),
                                run.subject(),
                                run.body());
                store.update(run);
                audit(agent, run, "SEQUENCE_COMPLETED");
                return;
            }
            if (step.type() == WorkflowDefinition.StepType.WAIT) {
                Instant due = progress.get(cursor).dueAt();
                if (due == null)
                    due =
                            WorkflowDefinition.dueAfter(
                                    progress.get(cursor - 1).at(),
                                    clock.zone(),
                                    step.businessDays());
                boolean complete = !now.isBefore(due);
                progress.set(
                        cursor,
                        new WorkflowStore.StepProgress(
                                step.id(),
                                step.type().name(),
                                step.name(),
                                complete ? "COMPLETED" : "WAITING",
                                complete ? now : null,
                                due,
                                null,
                                null,
                                null,
                                null));
                run =
                        evolve(
                                run,
                                complete ? "QUEUED" : "WAITING",
                                run.messageStatus(),
                                run.sentAt(),
                                due,
                                null,
                                run.taskStatus(),
                                complete ? cursor + 1 : cursor,
                                progress,
                                run.clientName(),
                                run.subject(),
                                run.body());
                store.update(run);
                if (!complete) return;
                continue;
            }
            Channel channel =
                    step.type() == WorkflowDefinition.StepType.EMAIL
                            ? Channel.EMAIL
                            : Channel.PHONE;
            var blocked = reasons(context, campaign, definition, channel, true);
            if (!blocked.isEmpty()) {
                if (context.context().suppressedChannels().contains(channel))
                    cancel(agent, run, "INELIGIBLE");
                return;
            }
            if (step.type() == WorkflowDefinition.StepType.EMAIL) {
                var subject =
                        definition.render(
                                step.email().subject(),
                                context.snapshot().getDisplayName(),
                                "your relationship manager");
                var body =
                        definition.render(
                                step.email().body(),
                                context.snapshot().getDisplayName(),
                                "your relationship manager");
                UUID logicalId =
                        UUID.nameUUIDFromBytes(
                                (run.id() + ":" + step.id())
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (!store.reserveDispatch(run, step.id(), now))
                    throw new IllegalStateException(
                            "Email step reservation already exists without committed progress");
                var receipt =
                        delivery.send(
                                new EmailDeliveryPort.Message(
                                        logicalId, null, null, null, subject, body));
                if (receipt.status() != EmailDeliveryPort.Status.CAPTURED)
                    throw new IllegalStateException("Only transactional capture is enabled");
                progress.set(
                        cursor,
                        new WorkflowStore.StepProgress(
                                step.id(),
                                step.type().name(),
                                step.name(),
                                "CAPTURED",
                                now,
                                null,
                                logicalId,
                                subject,
                                body,
                                null));
                run =
                        evolve(
                                run,
                                "QUEUED",
                                "CAPTURED",
                                run.sentAt() == null ? now : run.sentAt(),
                                null,
                                null,
                                "NONE",
                                cursor + 1,
                                progress,
                                run.clientName(),
                                subject,
                                body);
                store.update(run);
                audit(agent, run, "EMAIL_CAPTURED:" + step.id());
            } else {
                progress.set(
                        cursor,
                        new WorkflowStore.StepProgress(
                                step.id(),
                                step.type().name(),
                                step.name(),
                                "OPEN",
                                now,
                                null,
                                null,
                                null,
                                null,
                                null));
                run =
                        evolve(
                                run,
                                "TASK_OPEN",
                                run.messageStatus(),
                                run.sentAt(),
                                run.dueAt(),
                                null,
                                "OPEN",
                                cursor + 1,
                                progress,
                                run.clientName(),
                                run.subject(),
                                run.body());
                store.update(run);
                audit(agent, run, "FOLLOW_UP_CREATED:" + step.id());
            }
        }
    }

    private static List<WorkflowStore.StepProgress> terminalProgress(
            Run r, String state, UUID response) {
        if (!List.of("RESPONDED", "CANCELLED").contains(state)) return r.progress();
        String lastEmail =
                r.progress().stream()
                        .filter(p -> p.messageId() != null)
                        .reduce((a, b) -> b)
                        .map(WorkflowStore.StepProgress::stepId)
                        .orElse("");
        return r.progress().stream()
                .map(
                        p ->
                                new WorkflowStore.StepProgress(
                                        p.stepId(),
                                        p.type(),
                                        p.name(),
                                        state.equals("RESPONDED") && p.stepId().equals(lastEmail)
                                                ? "RESPONSE_RECORDED"
                                                : List.of("PENDING", "WAITING", "OPEN")
                                                                .contains(p.status())
                                                        ? "CANCELLED"
                                                        : p.status(),
                                        p.at(),
                                        p.dueAt(),
                                        p.messageId(),
                                        p.subject(),
                                        p.body(),
                                        p.stepId().equals(lastEmail)
                                                ? response
                                                : p.responseAttemptId()))
                .toList();
    }

    private static Run evolve(
            Run r,
            String state,
            String status,
            Instant sent,
            Instant due,
            UUID response,
            String task,
            int cursor,
            List<WorkflowStore.StepProgress> progress,
            String name,
            String subject,
            String body) {
        return new Run(
                r.id(),
                r.workflowId(),
                r.versionId(),
                r.campaignId(),
                r.clientId(),
                r.agentId(),
                r.occasion(),
                state,
                status,
                sent,
                due,
                r.expiresAt(),
                subject,
                body,
                response,
                task,
                cursor,
                progress,
                name);
    }

    private boolean lock(String agent, UUID clientId) {
        if (!access.mayWrite(agent, clientId)) return false;
        engagements
                .lockForWrite(clientId)
                .orElseThrow(
                        () ->
                                WorkflowDefinition.invalid(
                                        "clientId",
                                        "Evaluate the client before workflow execution"));
        return true;
    }

    private List<String> reasons(
            ClientContextLoader.ClientContext c,
            Campaign campaign,
            WorkflowDefinition d,
            Channel channel,
            boolean audience) {
        Instant now = clock.now();
        var reasons = new ArrayList<String>();
        if (campaign.getStatus() != CampaignStatus.ACTIVE
                || campaign.getStartDate().isAfter(clock.today())
                || (campaign.getEndDate() != null && campaign.getEndDate().isBefore(clock.today())))
            reasons.add("Campaign is not active in its date window");
        if (audience
                && clock.wholeMonthsBetween(
                                c.engagement().lastSuccessfulContactAt() == null
                                        ? clock.startOf(c.snapshot().getRelationshipStart())
                                        : c.engagement().lastSuccessfulContactAt(),
                                now)
                        < d.noSuccessfulContactMonths())
            reasons.add("Successful contact or relationship start is too recent");
        if (channel == Channel.PHONE && c.context().suppressedChannels().contains(Channel.EMAIL))
            reasons.add("Email consent withdrawn; cancel follow-up");
        boolean matches =
                CriteriaEvaluator.matches(
                        CriteriaParser.parse(campaign.getCriteria()), c.attributes());
        if (!matches) reasons.add("Existing campaign criteria exclude this client");
        var inCampaign =
                c.attempts().stream()
                        .filter(a -> campaign.getCampaignId().equals(a.campaignId()))
                        .toList();
        // Dispatch reservations and manually logged outbound attempts both consume campaign cap.
        int count =
                (int)
                        c.context().recentOutbound().stream()
                                .filter(a -> campaign.getCampaignId().equals(a.campaignId()))
                                .count();
        var facts =
                new CampaignFacts(
                        campaign.getCampaignId(),
                        campaign.getAttemptCap(),
                        count,
                        inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.CONVERTED),
                        inCampaign.stream().anyMatch(a -> a.outcome() == Outcome.NOT_INTERESTED),
                        matches);
        rules.checkLog(c.context(), facts, channel, Direction.OUTBOUND, now, now)
                .forEach(v -> reasons.add(v.code() + ": " + v.message()));
        if (campaign.getControlShare().signum() != 0)
            reasons.add("Check-in workflows require zero campaign control share");
        return reasons;
    }

    private static String occasion(ClientContextLoader.ClientContext c) {
        return c.engagement().lastSuccessfulContactAt() == null
                ? "relationship:" + c.snapshot().getRelationshipStart()
                : "contact:" + c.engagement().lastSuccessfulContactAt();
    }

    private static boolean active(Run r) {
        return List.of("QUEUED", "WAITING", "TASK_OPEN").contains(r.state());
    }

    private void cancel(String agent, Run r, String why) {
        store.update(
                change(
                        r,
                        "CANCELLED",
                        r.messageStatus(),
                        r.sentAt(),
                        r.dueAt(),
                        r.responseAttemptId(),
                        "CANCELLED"));
        audit(agent, r, why);
    }

    private void audit(String agent, Run run, String action) {
        events.publish(
                EventType.WORKFLOW_RUN_CHANGED,
                run.clientId(),
                agent,
                Map.of("runId", run.id(), "action", action, "versionId", run.versionId()));
    }

    private static Run change(
            Run r,
            String state,
            String status,
            Instant sent,
            Instant due,
            UUID response,
            String task) {
        return new Run(
                r.id(),
                r.workflowId(),
                r.versionId(),
                r.campaignId(),
                r.clientId(),
                r.agentId(),
                r.occasion(),
                state,
                status,
                sent,
                due,
                r.expiresAt(),
                r.subject(),
                r.body(),
                response,
                task,
                r.nextStep(),
                terminalProgress(r, state, response),
                r.clientName());
    }
}

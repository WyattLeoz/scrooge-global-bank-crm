package com.scrooge.crm.engagementoutreach.domain.workflow;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * All mutations participate in the service transaction. Locks serialize workers and
 * response/dispatch.
 */
public interface WorkflowStore {
    String SHARED = "@shared";

    record Workflow(
            UUID id,
            UUID campaignId,
            String owner,
            WorkflowDefinition draft,
            long revision,
            UUID publishedVersion,
            boolean paused,
            boolean stopped) {}

    record Version(UUID id, UUID workflowId, WorkflowDefinition definition, Instant publishedAt) {}

    record Run(
            UUID id,
            UUID workflowId,
            UUID versionId,
            UUID campaignId,
            UUID clientId,
            String agentId,
            String occasion,
            String state,
            String messageStatus,
            Instant sentAt,
            Instant dueAt,
            Instant expiresAt,
            String subject,
            String body,
            UUID responseAttemptId,
            String taskStatus,
            Integer nextStep,
            List<StepProgress> progress,
            String clientName) {
        public Run {
            nextStep = nextStep == null ? 0 : nextStep;
            progress = progress == null ? List.of() : List.copyOf(progress);
        }

        public Run(
                UUID id,
                UUID workflowId,
                UUID versionId,
                UUID campaignId,
                UUID clientId,
                String agentId,
                String occasion,
                String state,
                String messageStatus,
                Instant sentAt,
                Instant dueAt,
                Instant expiresAt,
                String subject,
                String body,
                UUID responseAttemptId,
                String taskStatus) {
            this(
                    id,
                    workflowId,
                    versionId,
                    campaignId,
                    clientId,
                    agentId,
                    occasion,
                    state,
                    messageStatus,
                    sentAt,
                    dueAt,
                    expiresAt,
                    subject,
                    body,
                    responseAttemptId,
                    taskStatus,
                    0,
                    List.of(),
                    null);
        }
    }

    record StepProgress(
            String stepId,
            String type,
            String name,
            String status,
            Instant at,
            Instant dueAt,
            UUID messageId,
            String subject,
            String body,
            UUID responseAttemptId) {}

    boolean reserveDispatch(Run run, String stepId, Instant at);

    List<Workflow> list(String owner);

    Workflow get(UUID id, boolean lock);

    Workflow save(
            UUID id,
            UUID campaignId,
            String owner,
            WorkflowDefinition draft,
            long expectedRevision);

    Version publish(UUID id, Instant now);

    Version version(UUID id);

    void control(UUID id, boolean paused, boolean stopped);

    List<Run> runs(UUID id);

    boolean insert(Run run);

    void update(Run run);

    List<com.scrooge.crm.engagementoutreach.domain.rules.ContactContext.OutboundAttempt> dispatches(
            UUID clientId);
}

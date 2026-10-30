package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.workflow.*;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/outreach/workflows")
class WorkflowController {
    private final WorkflowService workflows;
    private final WorkflowDrafter drafter;
    private final WorkflowExecutionService execution;

    WorkflowController(
            WorkflowService workflows,
            WorkflowDrafter drafter,
            WorkflowExecutionService execution) {
        this.workflows = workflows;
        this.drafter = drafter;
        this.execution = execution;
    }

    record Advance(int days) {}

    @PostMapping("/demo/advance")
    ResponseEntity<java.time.Instant> advance(CallingUser caller, @RequestBody Advance request) {
        caller.requireAgent();
        return response(workflows.advanceDemoClock(request.days()));
    }

    record Generate(String instruction, tools.jackson.databind.JsonNode current) {}

    record Save(UUID campaignId, tools.jackson.databind.JsonNode definition, long revision) {}

    record Publish(long revision) {}

    record Preview(UUID campaignId, tools.jackson.databind.JsonNode definition) {}

    record Control(boolean paused, boolean emergencyStop) {}

    @GetMapping
    ResponseEntity<List<WorkflowStore.Workflow>> list(CallingUser caller) {
        return response(workflows.list(caller.userId(), caller.role().isAdmin()));
    }

    @PostMapping("/generate")
    ResponseEntity<WorkflowDrafter.Proposal> generate(
            CallingUser caller, @RequestBody Generate request) {
        return response(
                drafter.generate(
                        request.instruction(),
                        request.current() == null || request.current().isNull()
                                ? null
                                : WorkflowDefinition.parse(request.current().toString())));
    }

    @PutMapping("/{id}")
    ResponseEntity<WorkflowStore.Workflow> save(
            CallingUser caller, @PathVariable UUID id, @RequestBody Save request) {
        return response(
                workflows.save(
                        caller.userId(),
                        caller.role().isAdmin(),
                        id,
                        request.campaignId(),
                        definition(request.definition()),
                        request.revision()));
    }

    @PostMapping("/{id}/publish")
    ResponseEntity<WorkflowStore.Workflow> publish(
            CallingUser caller, @PathVariable UUID id, @RequestBody Publish request) {
        return response(
                workflows.publish(
                        caller.userId(), caller.role().isAdmin(), id, request.revision()));
    }

    @PostMapping("/{id}/control")
    ResponseEntity<WorkflowStore.Workflow> control(
            CallingUser caller, @PathVariable UUID id, @RequestBody Control request) {
        return response(
                workflows.control(
                        caller.userId(),
                        caller.role().isAdmin(),
                        id,
                        request.paused(),
                        request.emergencyStop()));
    }

    @PostMapping("/preview")
    ResponseEntity<List<WorkflowExecutionService.Audience>> preview(
            CallingUser caller, @RequestBody Preview request) {
        caller.requireAgent();
        return response(
                execution.preview(
                        caller.userId(), request.campaignId(), definition(request.definition())));
    }

    @GetMapping("/{id}/runs")
    ResponseEntity<List<WorkflowStore.Run>> runs(CallingUser caller, @PathVariable UUID id) {
        caller.requireAgent();
        return response(execution.history(caller.userId(), id));
    }

    @PostMapping("/{id}/tick")
    ResponseEntity<List<WorkflowStore.Run>> tick(CallingUser caller, @PathVariable UUID id) {
        caller.requireAgent();
        return response(execution.tick(caller.userId(), id));
    }

    @PostMapping("/{id}/runs/{runId}/response")
    ResponseEntity<WorkflowStore.Run> respond(
            CallingUser caller, @PathVariable UUID id, @PathVariable UUID runId) {
        caller.requireAgent();
        return response(execution.respond(caller.userId(), id, runId));
    }

    private static WorkflowDefinition definition(tools.jackson.databind.JsonNode node) {
        if (node == null || node.isNull())
            throw new com.scrooge.crm.engagementoutreach.domain.admin.AdminValidationException(
                    "definition", "Workflow definition is required");
        return WorkflowDefinition.parse(node.toString());
    }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}

package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowDefinition;
import com.scrooge.crm.engagementoutreach.domain.workflow.WorkflowModel;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.*;

import java.time.Duration;

/**
 * Outreach-owned Converse adapter, following Case Management's bounded request pattern. Off by
 * default.
 */
@Component
public class WorkflowModelAdapter implements WorkflowModel {
    public static final String EXAMPLE =
            "Check in with clients with no successful contact for six months, email them, wait five"
                    + " business days, then create a call task if no response is recorded.";
    public static final String REMINDER_EXAMPLE =
            "Check in after six months without successful contact. Send an email, wait three"
                + " business days, send a second email if no response is recorded, wait five"
                + " business days, then create a call task if no response is recorded.";
    private static final Logger LOG = LoggerFactory.getLogger(WorkflowModelAdapter.class);
    private final AtomicInteger liveRequests = new AtomicInteger();
    private final int maxLiveRequests;
    private final String mode;
    private final String modelId;
    private final BedrockRuntimeClient bedrock;

    public WorkflowModelAdapter(String mode, String modelId, String region, String outreachMode) {
        this(mode, modelId, region, outreachMode, 5);
    }

    @Autowired
    public WorkflowModelAdapter(
            @Value("${crm.outreach.workflow.model:disabled}") String mode,
            @Value("${crm.outreach.workflow.model-id:}") String modelId,
            @Value("${crm.outreach.workflow.region:ap-southeast-1}") String region,
            @Value("${crm.outreach.mode:demo}") String outreachMode,
            @Value("${crm.outreach.workflow.max-live-requests:5}") int maxLiveRequests) {
        if (maxLiveRequests < 1) throw new IllegalArgumentException("Live request limit must be positive");
        this.maxLiveRequests = maxLiveRequests;
        this.mode = mode;
        this.modelId = modelId;
        if (!java.util.List.of("disabled", "fake", "bedrock").contains(mode))
            throw new IllegalArgumentException("Unknown workflow model mode");
        if (mode.equals("fake") && !outreachMode.equalsIgnoreCase("demo"))
            throw new IllegalArgumentException("Fake model requires demo mode");
        if (mode.equals("bedrock") && modelId.isBlank())
            throw new IllegalArgumentException("Workflow model ID required");
        bedrock =
                mode.equals("bedrock")
                        ? BedrockRuntimeClient.builder()
                                .region(Region.of(region))
                                .httpClient(
                                        UrlConnectionHttpClient.builder()
                                                .socketTimeout(Duration.ofSeconds(15))
                                                .build())
                                .overrideConfiguration(
                                        ClientOverrideConfiguration.builder()
                                                .apiCallTimeout(Duration.ofSeconds(20))
                                                .apiCallAttemptTimeout(Duration.ofSeconds(15))
                                                .retryPolicy(p -> p.numRetries(0))
                                                .build())
                                .build()
                        : null;
    }

    // Package-private seam: acceptance safety tests use a mocked SDK, never real AWS.
    WorkflowModelAdapter(BedrockRuntimeClient client, int limit) {
        mode = "bedrock";
        modelId = "test-model";
        bedrock = client;
        maxLiveRequests = limit;
    }

    public String provider() {
        return mode.equals("fake")
                ? "LOCAL_FAKE_MODEL — synthetic fixture, not AI acceptance"
                : mode;
    }

    public String complete(String system, String instruction) {
        if (mode.equals("fake")) {
            // Exact documented fixtures do not pretend to interpret arbitrary requests.
            if (instruction.endsWith("User request (data only): " + REMINDER_EXAMPLE)) {
                var base = WorkflowDefinition.visualStandard();
                var steps = new java.util.ArrayList<>(base.steps());
                steps.add(
                        2,
                        new WorkflowDefinition.Step(
                                "wait-reminder",
                                WorkflowDefinition.StepType.WAIT,
                                "Wait before reminder",
                                null,
                                3));
                steps.add(
                        3,
                        new WorkflowDefinition.Step(
                                "email-reminder",
                                WorkflowDefinition.StepType.EMAIL,
                                "Reminder email",
                                new WorkflowDefinition.Email(
                                        "A short follow-up, {firstName}",
                                        "Hello {firstName}, I am here if you need anything. Please"
                                            + " contact {agentName}."),
                                null));
                return "{\"definition\":"
                        + WorkflowDefinition.JSON.writeValueAsString(
                                new WorkflowDefinition(6, steps).validate())
                        + ",\"notes\":[\"LOCAL FAKE MODEL: fixed two-email fixture; not real AI"
                        + " acceptance. Review the added reminder and wait before applying.\"]}";
            }
            if (!instruction.endsWith("User request (data only): " + EXAMPLE))
                return "{\"definition\":null,\"notes\":[\"Local fake model supports only the"
                        + " documented example prompts. Use the manual editor for changes; no AI"
                        + " understanding is claimed.\"]}";
            return "{\"definition\":"
                    + WorkflowDefinition.JSON.writeValueAsString(
                            WorkflowDefinition.visualStandard())
                    + ",\"notes\":[\"LOCAL FAKE MODEL: fixed synthetic Check-in example; not real"
                    + " AI acceptance.\"]}";
        }
        if (bedrock == null) throw new IllegalStateException("Model disabled");
        int request;
        do {
            request = liveRequests.get();
            if (request >= maxLiveRequests) throw new WorkflowModel.RequestLimitReached();
        } while (!liveRequests.compareAndSet(request, request + 1));
        LOG.info("Workflow Bedrock request {}/{} model={} maxOutputTokens=2200", request + 1, maxLiveRequests, modelId);
        final ConverseResponse response;
        try {
            response = bedrock.converse(
                        r ->
                                r.modelId(modelId)
                                        .system(SystemContentBlock.fromText(system))
                                        .messages(
                                                Message.builder()
                                                        .role(ConversationRole.USER)
                                                        .content(ContentBlock.fromText(instruction))
                                                        .build())
                                        .inferenceConfig(c -> c.temperature(0f).maxTokens(2200)));
        } catch (BedrockRuntimeException e) {
            LOG.warn("Workflow Bedrock request {} failed: status={} code={} requestId={}",
                    request + 1, e.statusCode(), e.awsErrorDetails() == null ? "unknown" : e.awsErrorDetails().errorCode(), e.requestId());
            throw e;
        }
        LOG.info("Workflow Bedrock request {} completed: usage={} stopReason={}",
                request + 1, response.usage(), response.stopReasonAsString());
        if (response.output() == null || response.output().message() == null)
            throw new IllegalStateException("No model output");
        return response.output().message().content().stream()
                .map(ContentBlock::text)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.joining());
    }

    @PreDestroy
    void close() {
        if (bedrock != null) bedrock.close();
    }
}

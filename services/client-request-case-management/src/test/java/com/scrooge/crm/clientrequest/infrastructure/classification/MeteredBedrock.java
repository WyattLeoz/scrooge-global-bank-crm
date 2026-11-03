package com.scrooge.crm.clientrequest.infrastructure.classification;

import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.infrastructure.config.ClassificationProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeServiceClientConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.ModelTimeoutException;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceUnavailableException;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real Bedrock adapter over a scripted Bedrock client, with its metric lines captured instead of printed, for
 * tests that check each feature writes one line per call. Each scripted step is an answer or a failure.
 */
public final class MeteredBedrock {

    public static final String MODEL = "apac.amazon.nova-lite-v1:0";
    public static final int INPUT_TOKENS = 120;
    public static final int OUTPUT_TOKENS = 30;

    private final Deque<Object> script = new ArrayDeque<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private final CircuitBreaker breaker = CircuitBreaker.ofDefaults("bedrock");
    private final LanguageModelPort model = new BedrockLanguageModelAdapter(
        new ClassificationProperties("bedrock", MODEL, "ap-southeast-1", 5), new Scripted(), breaker,
        new AiMetricLines(new PrintStream(captured, true, StandardCharsets.UTF_8),
            Clock.fixed(Instant.parse("2026-11-03T00:00:00Z"), ZoneOffset.UTC)));

    /** Bedrock answers these, in turn. */
    public MeteredBedrock answers(String... texts) {
        script.addAll(Arrays.asList(texts));
        return this;
    }

    /** Bedrock fails with this on the next call. */
    public MeteredBedrock fails(RuntimeException failure) {
        script.add(failure);
        return this;
    }

    public LanguageModelPort model() {
        return model;
    }

    public CircuitBreaker breaker() {
        return breaker;
    }

    /** Calls that reached Bedrock. */
    public int calls() {
        return calls.get();
    }

    /** Every captured stdout line, each parsed as the JSON object it must be on its own. */
    public List<JsonNode> lines() {
        String out = captured.toString(StandardCharsets.UTF_8);
        if (out.isEmpty()) {
            return List.of();
        }
        JsonMapper json = JsonMapper.builder().build();
        return out.lines().map(json::readTree).toList();
    }

    public String raw() {
        return captured.toString(StandardCharsets.UTF_8);
    }

    /** The outcome of each line, in order, for this feature. */
    public List<String> outcomes(String feature) {
        return lines().stream().filter(line -> feature.equals(line.get("feature").asString()))
            .map(line -> line.get("outcome").asString()).toList();
    }

    public static RuntimeException timeout() {
        return ModelTimeoutException.builder().message("synthetic model timeout").build();
    }

    public static RuntimeException readTimeout() {
        return SdkClientException.builder().message("synthetic read").cause(new SocketTimeoutException("Read timed out")).build();
    }

    public static RuntimeException throttled() {
        return ThrottlingException.builder().statusCode(429).message("synthetic throttling").build();
    }

    public static RuntimeException unavailable() {
        return ServiceUnavailableException.builder().statusCode(503).message("synthetic outage").build();
    }

    private final class Scripted implements BedrockRuntimeClient {

        @Override
        public ConverseResponse converse(ConverseRequest request) {
            calls.incrementAndGet();
            Object next = script.removeFirst();
            if (next instanceof RuntimeException failure) {
                throw failure;
            }
            return ConverseResponse.builder()
                .output(ConverseOutput.fromMessage(Message.builder().role(ConversationRole.ASSISTANT)
                    .content(ContentBlock.fromText((String) next)).build()))
                .usage(TokenUsage.builder().inputTokens(INPUT_TOKENS).outputTokens(OUTPUT_TOKENS)
                    .totalTokens(INPUT_TOKENS + OUTPUT_TOKENS).build())
                .build();
        }

        @Override
        public String serviceName() {
            return "bedrock-runtime";
        }

        @Override
        public BedrockRuntimeServiceClientConfiguration serviceClientConfiguration() {
            return null;
        }

        @Override
        public void close() {
        }
    }
}

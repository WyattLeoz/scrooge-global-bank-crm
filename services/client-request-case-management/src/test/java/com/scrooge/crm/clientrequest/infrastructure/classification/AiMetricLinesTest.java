package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One EMF line per Bedrock call, which CloudWatch can extract: the whole log line is the metric object. */
class AiMetricLinesTest {

    private final MeteredBedrock bedrock = new MeteredBedrock();

    @Test
    void aUsedAnswerIsOneOkLineWithLatencyAndTokensInTheCrmAiNamespace() {
        bedrock.answers("{\"category\": \"GENERAL_ENQUIRY\"}");

        Optional<String> answer = bedrock.model().ask(AiFeature.CLASSIFICATION, "system prompt", "client email body", 300, 0.0,
            Optional::ofNullable);

        assertThat(answer).isPresent();
        assertThat(bedrock.raw()).startsWith("{\"_aws\":").endsWith("}" + System.lineSeparator());
        JsonNode line = bedrock.lines().getFirst();
        assertThat(bedrock.lines()).hasSize(1);
        assertThat(line.get("feature").asString()).isEqualTo("classification");
        assertThat(line.get("model").asString()).isEqualTo(MeteredBedrock.MODEL);
        assertThat(line.get("outcome").asString()).isEqualTo("ok");
        assertThat(line.get("Calls").asInt()).isEqualTo(1);
        assertThat(line.get("Latency").isNumber()).isTrue();
        assertThat(line.get("InputTokens").asInt()).isEqualTo(MeteredBedrock.INPUT_TOKENS);
        assertThat(line.get("OutputTokens").asInt()).isEqualTo(MeteredBedrock.OUTPUT_TOKENS);

        JsonNode aws = line.get("_aws");
        assertThat(aws.get("Timestamp").asLong()).isEqualTo(1793664000000L);
        JsonNode calls = aws.get("CloudWatchMetrics").get(0);
        assertThat(calls.get("Namespace").asString()).isEqualTo("CRM/AI");
        assertThat(calls.get("Dimensions").toString()).isEqualTo("[[\"feature\",\"outcome\"],[\"outcome\"]]");
        assertThat(calls.get("Metrics").toString()).isEqualTo("[{\"Name\":\"Calls\",\"Unit\":\"Count\"}]");
        JsonNode measured = aws.get("CloudWatchMetrics").get(1);
        assertThat(measured.get("Dimensions").toString()).isEqualTo("[[\"feature\",\"model\"]]");
        assertThat(measured.get("Metrics").toString()).isEqualTo("[{\"Name\":\"Latency\",\"Unit\":\"Milliseconds\"},"
            + "{\"Name\":\"InputTokens\",\"Unit\":\"Count\"},{\"Name\":\"OutputTokens\",\"Unit\":\"Count\"}]");
        assertThat(bedrock.raw()).doesNotContain("system prompt", "client email body", "GENERAL_ENQUIRY");
    }

    @Test
    void anAnswerTheCheckRejectsIsBlocked() {
        bedrock.answers("not what was asked", "also unusable");

        assertThat(bedrock.model().ask(AiFeature.PRIORITY_RULES, "s", "u", 300, 0.0, text -> Optional.empty())).isEmpty();
        assertThatThrownBy(() -> bedrock.model().ask(AiFeature.PRIORITY_RULES, "s", "u", 300, 0.0, text -> {
            throw new IllegalArgumentException("check failed");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(bedrock.outcomes("priority-rules")).containsExactly("blocked", "blocked");
    }

    @Test
    void failuresAreTimeoutThrottledOrFallbackOneLineEachWithoutTokens() {
        bedrock.fails(MeteredBedrock.timeout()).fails(MeteredBedrock.readTimeout()).fails(MeteredBedrock.throttled())
            .fails(MeteredBedrock.unavailable());

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> bedrock.model().ask(AiFeature.REPLY_DRAFT, "s", "u", 300, 0.0, Optional::ofNullable))
                .isInstanceOf(RuntimeException.class);
        }

        assertThat(bedrock.outcomes("reply-draft")).containsExactly("timeout", "timeout", "throttled", "fallback");
        assertThat(bedrock.lines()).allSatisfy(line -> {
            assertThat(line.has("Latency")).isTrue();
            assertThat(line.has("InputTokens")).isFalse();
        });
    }

    @Test
    void anOpenBreakerIsFallbackWithNoLatencyAndNoRequest() {
        bedrock.breaker().transitionToOpenState();

        assertThatThrownBy(() -> bedrock.model().ask(AiFeature.CLIENT_MEMORY, "s", "u", 300, 0.0, Optional::ofNullable))
            .isInstanceOf(CallNotPermittedException.class);

        JsonNode line = bedrock.lines().getFirst();
        assertThat(bedrock.lines()).hasSize(1);
        assertThat(line.get("outcome").asString()).isEqualTo("fallback");
        assertThat(line.has("Latency")).isFalse();
        assertThat(line.get("_aws").get("CloudWatchMetrics")).hasSize(1);
        assertThat(bedrock.calls()).isZero();
    }
}

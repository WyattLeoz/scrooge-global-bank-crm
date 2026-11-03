package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.scrooge.crm.clientrequest.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.classification.RequestClassifier;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRuleDrafter;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRules;
import com.scrooge.crm.clientrequest.infrastructure.config.ClassificationProperties;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeServiceClientConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceUnavailableException;

/** Bedrock's breaker: open, no request is sent, and each feature takes its non-AI path or answers 503. */
class BedrockCircuitBreakerTest {

    private static final int WINDOW = 4;

    private final FailingBedrock bedrock = new FailingBedrock();
    private final CircuitBreaker breaker = CircuitBreakerConfiguration.registry(
            new CircuitBreakerProperties(WINDOW, WINDOW, 50, Duration.ofMinutes(5), 1))
        .circuitBreaker(CircuitBreakerConfiguration.BEDROCK);
    private final BedrockLanguageModelAdapter model = new BedrockLanguageModelAdapter(
        new ClassificationProperties("bedrock", "test-model", "ap-southeast-1", 5), bedrock, breaker,
        new AiMetricLines(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()), java.time.Clock.systemUTC()));

    @Test
    void repeatedFailuresOpenTheBreakerAndClassificationUsesKeywordRulesWithoutCallingBedrock() {
        RequestClassifier classifier = new RequestClassifier(model, 0.6);
        for (int i = 0; i < WINDOW; i++) {
            assertThat(classifier.classify("Change of address", "I moved house").classifiedBy())
                .isEqualTo(Classification.KEYWORD_RULES);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int sent = bedrock.calls.get();

        Classification classification = classifier.classify("Change of address", "I moved house");

        assertThat(classification.classifiedBy()).isEqualTo(Classification.KEYWORD_RULES);
        assertThat(bedrock.calls).as("an open breaker sends nothing").hasValue(sent);
    }

    @Test
    void aFeatureWithoutANonAiAnswerIs503WhenTheBreakerIsOpen() throws Exception {
        breaker.transitionToOpenState();
        PriorityRuleDrafter drafter = new PriorityRuleDrafter(model);

        assertThatThrownBy(() -> drafter.draft("stolen cards first", PriorityRules.DEFAULT))
            .isInstanceOf(DependencyUnavailableException.class);
        var mvc = MockMvcBuilders.standaloneSetup(new DraftController(drafter))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/draft")).andExpect(status().isServiceUnavailable());
        assertThat(bedrock.calls).hasValue(0);
    }

    @RestController
    static class DraftController {
        private final PriorityRuleDrafter drafter;

        DraftController(PriorityRuleDrafter drafter) {
            this.drafter = drafter;
        }

        @GetMapping("/draft")
        String draft() {
            return drafter.draft("stolen cards first", PriorityRules.DEFAULT).notes();
        }
    }

    /** Bedrock failing on every call, counting the calls that reach it. */
    static final class FailingBedrock implements BedrockRuntimeClient {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public ConverseResponse converse(ConverseRequest request) {
            calls.incrementAndGet();
            throw ServiceUnavailableException.builder().message("synthetic outage").build();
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

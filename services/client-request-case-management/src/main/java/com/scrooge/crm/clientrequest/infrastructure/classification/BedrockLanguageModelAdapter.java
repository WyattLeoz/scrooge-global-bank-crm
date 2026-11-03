package com.scrooge.crm.clientrequest.infrastructure.classification;

import com.scrooge.crm.clientrequest.domain.classification.AiFeature;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.infrastructure.config.ClassificationProperties;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.annotation.PreDestroy;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClientBuilder;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.ModelTimeoutException;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;

/**
 * Amazon Bedrock's Converse API: one request shape for every model Bedrock serves (Amazon Nova, Meta
 * Llama, Mistral, Anthropic, Cohere and others), so the model is just {@code model-id}. Credentials come
 * from the default AWS chain (the ECS task role when deployed); none are configured here.
 *
 * <p>With {@code provider: keywords} this adapter is present but disabled and never builds a client.
 *
 * <p>Every call goes through the Bedrock circuit breaker. Open, it fails at once without a request, like
 * any provider failure, so each feature takes its non-AI path (keyword rules, the standard reply, "can't
 * tell") or, where it has none, answers 503. A model answer is never assumed.
 *
 * <p>Every call also writes one metric line ({@link AiMetricLines}) once its outcome is known: {@code ok} when the
 * feature's check used the answer, {@code blocked} when the check rejected it, {@code timeout}, {@code throttled},
 * or {@code fallback} for any other failure, an open breaker included.
 */
@Component
class BedrockLanguageModelAdapter implements LanguageModelPort {

    private final ClassificationProperties properties;
    private final BedrockRuntimeClient client;
    private final CircuitBreaker breaker;
    private final AiMetricLines metrics;

    @Autowired
    BedrockLanguageModelAdapter(ClassificationProperties properties, CircuitBreakerRegistry breakers, AiMetricLines metrics) {
        this(properties, properties.usesBedrock() ? client(properties) : null,
            breakers.circuitBreaker(CircuitBreakerConfiguration.BEDROCK), metrics);
    }

    BedrockLanguageModelAdapter(ClassificationProperties properties, BedrockRuntimeClient client, CircuitBreaker breaker,
                                AiMetricLines metrics) {
        this.properties = properties;
        this.client = client;
        this.breaker = breaker;
        this.metrics = metrics;
    }

    private static BedrockRuntimeClient client(ClassificationProperties properties) {
        BedrockRuntimeClientBuilder builder = BedrockRuntimeClient.builder()
            .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(properties.timeoutSeconds())).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .build());
        if (properties.region() != null && !properties.region().isBlank()) {
            builder.region(Region.of(properties.region().strip()));
        }
        return builder.build();
    }

    @Override
    public boolean isEnabled() {
        return client != null;
    }

    @Override
    public String modelId() {
        return properties.modelId();
    }

    @Override
    public String complete(String systemPrompt, String userMessage, int maxTokens, double temperature) {
        return ask(AiFeature.OTHER, systemPrompt, userMessage, maxTokens, temperature, Optional::ofNullable).orElse(null);
    }

    @Override
    public <T> Optional<T> ask(AiFeature feature, String systemPrompt, String userMessage, int maxTokens, double temperature,
                               Function<String, Optional<T>> check) {
        if (client == null) {
            throw new IllegalStateException("Bedrock is not configured");
        }
        long started = System.nanoTime();
        ConverseResponse response;
        try {
            response = breaker.executeSupplier(() -> client.converse(request -> request
                .modelId(properties.modelId())
                .system(SystemContentBlock.fromText(systemPrompt))
                .messages(Message.builder().role(ConversationRole.USER).content(ContentBlock.fromText(userMessage)).build())
                .inferenceConfig(config -> config.temperature((float) temperature).maxTokens(maxTokens))));
        } catch (RuntimeException e) {
            Long latency = e instanceof CallNotPermittedException ? null : millisSince(started);
            metrics.write(feature.value(), properties.modelId(), outcomeOf(e), latency, null, null);
            throw e;
        }
        long latency = millisSince(started);
        Integer input = response.usage() == null ? null : response.usage().inputTokens();
        Integer output = response.usage() == null ? null : response.usage().outputTokens();
        String outcome = "blocked";
        try {
            Optional<T> checked = check.apply(text(response));
            if (checked.isPresent()) {
                outcome = "ok";
            }
            return checked;
        } finally {
            metrics.write(feature.value(), properties.modelId(), outcome, latency, input, output);
        }
    }

    private static String text(ConverseResponse response) {
        if (response.output() == null || response.output().message() == null) {
            return null;
        }
        return response.output().message().content().stream()
            .map(ContentBlock::text)
            .filter(text -> text != null)
            .collect(Collectors.joining());
    }

    /** timeout, throttled, or fallback for any other failure (the feature goes on without the model). */
    static String outcomeOf(RuntimeException failure) {
        if (failure instanceof ThrottlingException
            || failure instanceof SdkServiceException service && service.statusCode() == 429) {
            return "throttled";
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiCallTimeoutException || cause instanceof ApiCallAttemptTimeoutException
                || cause instanceof ModelTimeoutException || cause instanceof SocketTimeoutException
                || cause instanceof HttpTimeoutException) {
                return "timeout";
            }
        }
        return "fallback";
    }

    private static long millisSince(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}

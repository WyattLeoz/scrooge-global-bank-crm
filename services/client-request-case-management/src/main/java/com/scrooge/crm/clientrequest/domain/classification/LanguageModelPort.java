package com.scrooge.crm.clientrequest.domain.classification;

import java.util.Optional;
import java.util.function.Function;

/**
 * Any chat model that takes a system prompt and one user message and answers with text. Nothing
 * vendor-specific (tool calling, structured output modes) is relied on, so swapping models is
 * configuration; {@link RequestClassifier} validates whatever comes back.
 */
public interface LanguageModelPort {

    /** False when no model is configured; classification then uses keyword rules only. */
    boolean isEnabled();

    /** Identifies the model in case history, e.g. a Bedrock model id. */
    String modelId();

    /** Short, deterministic answers, as classification needs. */
    default String complete(String systemPrompt, String userMessage) {
        return complete(systemPrompt, userMessage, 300, 0.0);
    }

    /**
     * @param maxTokens upper bound on the answer's length
     * @param temperature 0 for the most likely wording, higher for more varied writing
     * @throws RuntimeException on any provider failure; the caller falls back
     */
    String complete(String systemPrompt, String userMessage, int maxTokens, double temperature);

    /**
     * One model call for {@code feature}, whose answer {@code check} accepts (present) or rejects (empty). Every
     * feature calls the model this way, so the Bedrock adapter can record each call once, with its outcome: used,
     * rejected by {@code check} ("blocked"), timed out, throttled, or failed. {@code check} must not throw for an
     * unusable answer; one that throws is recorded as blocked and its exception rethrown.
     *
     * @throws RuntimeException on any provider failure, as {@link #complete}; the caller falls back
     */
    default <T> Optional<T> ask(AiFeature feature, String systemPrompt, String userMessage, int maxTokens, double temperature,
                                Function<String, Optional<T>> check) {
        return check.apply(complete(systemPrompt, userMessage, maxTokens, temperature));
    }
}

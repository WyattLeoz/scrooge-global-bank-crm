package com.scrooge.crm.clientrequest.domain.classification;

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

    /** @throws RuntimeException on any provider failure; the caller falls back */
    String complete(String systemPrompt, String userMessage);
}

package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.ai.*} - which {@code ChatCompletionPort}
 * adapter is active and its credentials. Constructor-bound, per AGENTS.md;
 * never {@code @Value} on a field. {@code apiKey} is never logged.
 *
 * <p>{@code provider=anthropic} is the only live provider and refuses to start
 * without a key: a copilot that silently answers nothing is worse than one
 * that says what is missing. A blank {@code model} (an unset or empty
 * {@code CRM_COPILOT_AI_MODEL}) falls back to {@link #DEFAULT_MODEL}, so an
 * empty line in {@code .env} cannot send an empty model name to the API.
 */
@ConfigurationProperties("crm.copilot.ai")
public record AiProperties(String provider, String apiKey, String model) {

    /** The model used when none is configured; override with {@code CRM_COPILOT_AI_MODEL}. */
    public static final String DEFAULT_MODEL = "claude-opus-5-5";

    public AiProperties {
        if ("anthropic".equals(provider) && (apiKey == null || apiKey.isBlank())) {
            throw new IllegalStateException(
                    "crm.copilot.ai.api-key (CRM_COPILOT_AI_API_KEY) must be set when crm.copilot.ai.provider=anthropic");
        }
        model = model == null || model.isBlank() ? DEFAULT_MODEL : model;
    }
}

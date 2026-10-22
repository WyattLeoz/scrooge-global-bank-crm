package com.scrooge.crm.clientrequest.infrastructure.classification;

import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.infrastructure.config.ClassificationProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClientBuilder;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;

/**
 * Amazon Bedrock's Converse API: one request shape for every model Bedrock serves (Amazon Nova, Meta
 * Llama, Mistral, Anthropic, Cohere and others), so the model is just {@code model-id}. Credentials come
 * from the default AWS chain (the ECS task role when deployed); none are configured here.
 *
 * <p>With {@code provider: keywords} this adapter is present but disabled and never builds a client.
 */
@Component
class BedrockLanguageModelAdapter implements LanguageModelPort {

    private final ClassificationProperties properties;
    private final BedrockRuntimeClient client;

    BedrockLanguageModelAdapter(ClassificationProperties properties) {
        this.properties = properties;
        if (!properties.usesBedrock()) {
            this.client = null;
            return;
        }
        BedrockRuntimeClientBuilder builder = BedrockRuntimeClient.builder()
            .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(properties.timeoutSeconds())).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .build());
        if (properties.region() != null && !properties.region().isBlank()) {
            builder.region(Region.of(properties.region().strip()));
        }
        this.client = builder.build();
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
        if (client == null) {
            throw new IllegalStateException("Bedrock is not configured");
        }
        ConverseResponse response = client.converse(request -> request
            .modelId(properties.modelId())
            .system(SystemContentBlock.fromText(systemPrompt))
            .messages(Message.builder().role(ConversationRole.USER).content(ContentBlock.fromText(userMessage)).build())
            .inferenceConfig(config -> config.temperature((float) temperature).maxTokens(maxTokens)));
        if (response.output() == null || response.output().message() == null) {
            return null;
        }
        return response.output().message().content().stream()
            .map(ContentBlock::text)
            .filter(text -> text != null)
            .collect(Collectors.joining());
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}

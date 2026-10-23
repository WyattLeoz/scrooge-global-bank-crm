package com.scrooge.crm.clientrequest.infrastructure.documents;

import com.scrooge.crm.clientrequest.domain.documents.DocumentModelPort;
import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClientBuilder;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentFormat;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentSource;
import software.amazon.awssdk.services.bedrockruntime.model.ImageBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ImageFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ImageSource;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;

/**
 * Sends a file to a Bedrock model through the Converse API: a PDF as a document block (every page is read),
 * an image as an image block. Credentials come from the default AWS chain (the task role when deployed).
 * With any provider other than {@code bedrock} it is present but disabled and never builds a client.
 */
@Component
class BedrockDocumentModelAdapter implements DocumentModelPort {

    private final DocumentReadingProperties properties;
    private final BedrockRuntimeClient client;

    BedrockDocumentModelAdapter(DocumentReadingProperties properties) {
        this.properties = properties;
        if (!properties.usesBedrock()) {
            this.client = null;
            return;
        }
        BedrockRuntimeClientBuilder builder = BedrockRuntimeClient.builder()
            .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(properties.timeoutSeconds())).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(properties.timeoutSeconds())).build());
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
    public String read(String systemPrompt, String instruction, byte[] file, String mimeType) {
        if (client == null) {
            throw new IllegalStateException("Bedrock document reading is not configured");
        }
        ConverseResponse response = client.converse(request -> request
            .modelId(properties.modelId())
            .system(SystemContentBlock.fromText(systemPrompt))
            .messages(Message.builder().role(ConversationRole.USER).content(fileBlock(file, mimeType), ContentBlock.fromText(instruction)).build())
            .inferenceConfig(config -> config.temperature(0f).maxTokens(4000)));
        if (response.output() == null || response.output().message() == null) {
            return null;
        }
        return response.output().message().content().stream().map(ContentBlock::text).filter(text -> text != null).collect(Collectors.joining());
    }

    static ContentBlock fileBlock(byte[] file, String mimeType) {
        SdkBytes bytes = SdkBytes.fromByteArray(file);
        if ("application/pdf".equals(mimeType)) {
            // Bedrock names each document; the client's file name is not sent.
            return ContentBlock.fromDocument(DocumentBlock.builder().format(DocumentFormat.PDF).name("document")
                .source(DocumentSource.fromBytes(bytes)).build());
        }
        ImageFormat format = switch (mimeType) {
            case "image/png" -> ImageFormat.PNG;
            case "image/jpeg" -> ImageFormat.JPEG;
            case "image/webp" -> ImageFormat.WEBP;
            case "image/gif" -> ImageFormat.GIF;
            default -> throw new IllegalArgumentException("Not a file type Bedrock reads: " + mimeType);
        };
        return ContentBlock.fromImage(ImageBlock.builder().format(format).source(ImageSource.fromBytes(bytes)).build());
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}

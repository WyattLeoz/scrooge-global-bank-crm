package com.scrooge.crm.clientrequest.infrastructure.documents;

import com.scrooge.crm.clientrequest.domain.documents.DocumentUnreadableException;
import com.scrooge.crm.clientrequest.domain.documents.TextReaderPort;
import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.textract.TextractClient;
import software.amazon.awssdk.services.textract.TextractClientBuilder;
import software.amazon.awssdk.services.textract.model.BadDocumentException;
import software.amazon.awssdk.services.textract.model.Block;
import software.amazon.awssdk.services.textract.model.BlockType;
import software.amazon.awssdk.services.textract.model.DocumentTooLargeException;
import software.amazon.awssdk.services.textract.model.InvalidParameterException;
import software.amazon.awssdk.services.textract.model.UnsupportedDocumentException;

/**
 * Amazon Textract's synchronous DetectDocumentText: images (JPEG, PNG, TIFF) and single-page PDFs,
 * sent as bytes, so nothing is stored in S3. Credentials come from the default AWS chain (the task
 * role when deployed). With {@code provider: none} this adapter is present but disabled.
 */
@Component
class TextractTextReader implements TextReaderPort {

    private final TextractClient client;

    TextractTextReader(DocumentReadingProperties properties) {
        if (!properties.usesTextract()) {
            this.client = null;
            return;
        }
        TextractClientBuilder builder = TextractClient.builder()
            .httpClient(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(30)).build())
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(30)).build());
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
    public String readText(byte[] document) {
        if (client == null) {
            throw new IllegalStateException("Textract is not configured");
        }
        try {
            return client.detectDocumentText(request -> request.document(d -> d.bytes(SdkBytes.fromByteArray(document))))
                .blocks().stream()
                .filter(block -> block.blockType() == BlockType.LINE)
                .map(Block::text)
                .collect(Collectors.joining("\n"));
        } catch (UnsupportedDocumentException | InvalidParameterException e) {
            throw new DocumentUnreadableException("This file type or page count cannot be read (PDFs must have one page)", e);
        } catch (BadDocumentException e) {
            throw new DocumentUnreadableException("The file looks damaged or is not a document image", e);
        } catch (DocumentTooLargeException e) {
            throw new DocumentUnreadableException("The document is too large to read", e);
        }
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}

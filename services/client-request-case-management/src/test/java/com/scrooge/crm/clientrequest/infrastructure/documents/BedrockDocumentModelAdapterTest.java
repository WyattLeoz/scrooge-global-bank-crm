package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.infrastructure.config.DocumentReadingProperties;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.bedrockruntime.model.DocumentFormat;
import software.amazon.awssdk.services.bedrockruntime.model.ImageFormat;

class BedrockDocumentModelAdapterTest {

    @Test
    void aPdfGoesAsADocumentWithoutTheClientsFileNameAndAnImageAsAnImage() {
        var pdf = BedrockDocumentModelAdapter.fileBlock(new byte[] {1, 2}, "application/pdf");
        assertThat(pdf.document().format()).isEqualTo(DocumentFormat.PDF);
        assertThat(pdf.document().name()).isEqualTo("document");
        assertThat(BedrockDocumentModelAdapter.fileBlock(new byte[] {1}, "image/jpeg").image().format()).isEqualTo(ImageFormat.JPEG);
        assertThatThrownBy(() -> BedrockDocumentModelAdapter.fileBlock(new byte[] {1}, "image/tiff")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withoutTheBedrockProviderNoClientIsBuilt() {
        var adapter = new BedrockDocumentModelAdapter(new DocumentReadingProperties("none", null, null, null));
        assertThat(adapter.isEnabled()).isFalse();
        assertThat(adapter.modelId()).isEqualTo("apac.amazon.nova-pro-v1:0");
    }
}

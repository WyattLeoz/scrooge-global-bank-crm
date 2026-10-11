package com.scrooge.crm.documentverification.ocr;

import com.scrooge.crm.documentverification.application.Ports;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.textract.TextractClient;
import software.amazon.awssdk.services.textract.model.BlockType;
import software.amazon.awssdk.services.textract.model.DetectDocumentTextRequest;
import software.amazon.awssdk.services.textract.model.Document;

@Component @Profile("!dev")
public class TextractOcr implements Ports.Ocr {
    private final TextractClient textract;
    public TextractOcr(TextractClient textract) { this.textract = textract; }
    public Map<String,Object> extract(byte[] image) {
        var response = textract.detectDocumentText(DetectDocumentTextRequest.builder()
            .document(Document.builder().bytes(SdkBytes.fromByteArray(image)).build()).build());
        List<Map<String,Object>> lines = new ArrayList<>();
        for (var block : response.blocks()) {
            if (block.blockType() != BlockType.LINE) continue;
            var box = block.geometry().boundingBox();
            lines.add(Map.of("id", block.id(), "text", block.text(), "confidence", block.confidence() / 100.0,
                "boundingBox", Map.of("left", box.left(), "top", box.top(), "width", box.width(), "height", box.height())));
        }
        return Map.of("provider", "TEXTRACT", "modelVersion", response.detectDocumentTextModelVersion(),
            "lines", lines, "fields", FieldCandidates.from(lines), "simulated", false);
    }
}

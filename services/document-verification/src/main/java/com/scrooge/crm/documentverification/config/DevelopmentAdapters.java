package com.scrooge.crm.documentverification.config;

import com.scrooge.crm.documentverification.application.Ports;
import com.scrooge.crm.documentverification.ocr.FieldCandidates;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Explicit local simulations: never register these adapters in a deployed profile. */
@Configuration @Profile("dev")
public class DevelopmentAdapters {
    @Bean Ports.Access localAccess() {
        return (authentication, client, action) -> {
            if (authentication == null || !authentication.isAuthenticated() || !"local-reviewer".equals(authentication.getName()))
                throw new IllegalArgumentException("Local authentication required");
            return UUID.fromString("00000000-0000-0000-0000-000000000001");
        };
    }
    @Bean Ports.Ocr localOcr() {
        return image -> Map.of("provider", "DEVELOPMENT_STUB", "simulated", true, "lines", List.of(), "fields", FieldCandidates.from(List.of()));
    }
    @Bean Ports.Inference localInference() {
        return (bytes, type) -> {
            try {
                var input=ImageIO.read(new ByteArrayInputStream(bytes));
                var mask=new BufferedImage(input.getWidth(), input.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
                mask.setRGB(0,0,0xffffffff);
                var buffer=new ByteArrayOutputStream(); ImageIO.write(mask,"PNG",buffer);
                return Map.ofEntries(Map.entry("contractVersion","1"),Map.entry("modelVersion","development-stub"),
                    Map.entry("checkpointSha256","development-stub"), Map.entry("sourceRevision","development-stub"),
                    Map.entry("simulated",true), Map.entry("width",input.getWidth()), Map.entry("height",input.getHeight()),
                    Map.entry("threshold",.5),Map.entry("maxTamperingScore",1.0),
                    Map.entry("flaggedFraction",1.0 / ((long)input.getWidth()*input.getHeight())),
                    Map.entry("maskEncoding","png-base64"),Map.entry("maskWhiteMeans","flagged"),
                    Map.entry("maskPngBase64",Base64.getEncoder().encodeToString(buffer.toByteArray())));
            } catch (Exception error) { throw new IllegalStateException("Local simulation failed",error); }
        };
    }
}

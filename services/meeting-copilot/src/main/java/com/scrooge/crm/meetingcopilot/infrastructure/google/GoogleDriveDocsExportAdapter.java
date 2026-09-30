package com.scrooge.crm.meetingcopilot.infrastructure.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExport;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportFailedException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportPort;
import com.scrooge.crm.meetingcopilot.infrastructure.config.GoogleDocsProperties;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Live {@link GoogleDocsExportPort}: uploads the document's HTML to Drive and
 * asks Drive to convert it to a Google Doc in the same call, so no separate
 * Docs API client is needed. Same shape as
 * {@link GoogleGmailExternalContextAdapter}: refresh-token grant via
 * {@link GoogleOAuth}, then one REST call.
 *
 * <p>Drive's multipart upload wants {@code multipart/related}, which Spring
 * has no writer for, so the small body is assembled by hand.
 *
 * <p>ponytail: one shared refresh token means every agent's export lands in
 * one Google account's Drive; per-agent OAuth if this ever ships beyond a demo.
 */
@Component
public class GoogleDriveDocsExportAdapter implements GoogleDocsExportPort {

    private static final String UPLOAD_URL =
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,webViewLink";
    private static final String BOUNDARY = "crm-copilot-export";
    private static final String GOOGLE_DOC_MIME_TYPE = "application/vnd.google-apps.document";

    private final RestClient restClient;
    private final GoogleDocsProperties properties;

    public GoogleDriveDocsExportAdapter(RestClient.Builder restClientBuilder, GoogleDocsProperties properties) {
        this.restClient = Objects.requireNonNull(restClientBuilder, "restClientBuilder").build();
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    @Override
    public GoogleDocsExport exportToGoogleDocs(GeneratedDocument document, String html) {
        if (!properties.enabled()) {
            throw new GoogleDocsExportNotConfiguredException();
        }
        try {
            String accessToken = GoogleOAuth.fetchAccessToken(
                    restClient, properties.clientId(), properties.clientSecret(), properties.refreshToken());

            UploadedFile file = restClient.post()
                    .uri(UPLOAD_URL)
                    .header("Authorization", "Bearer " + accessToken)
                    .contentType(MediaType.parseMediaType("multipart/related; boundary=" + BOUNDARY))
                    .body(multipartBody(docName(document), html))
                    .retrieve()
                    .body(UploadedFile.class);

            if (file == null || file.webViewLink() == null) {
                throw new IllegalStateException("Drive returned no link for the uploaded document");
            }
            return new GoogleDocsExport(file.webViewLink());
        } catch (RuntimeException e) {
            // Broad catch is deliberate: any network, HTTP-status or parsing failure must
            // surface as the same typed error - never a silent or fake success. The cause
            // is kept for debugging; the handler logs only its type.
            throw new GoogleDocsExportFailedException(document.id(), e);
        }
    }

    /** Kind and version only - enum name and an int, so safe to embed in JSON without escaping. */
    private static String docName(GeneratedDocument document) {
        return document.kind().name().replace('_', ' ') + " v" + document.version();
    }

    private static byte[] multipartBody(String name, String html) {
        String metadata = "{\"name\":\"" + name + "\",\"mimeType\":\"" + GOOGLE_DOC_MIME_TYPE + "\"}";
        String body = "--" + BOUNDARY + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + metadata + "\r\n"
                + "--" + BOUNDARY + "\r\n"
                + "Content-Type: text/html; charset=UTF-8\r\n\r\n"
                + html + "\r\n"
                + "--" + BOUNDARY + "--";
        return body.getBytes(StandardCharsets.UTF_8);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UploadedFile(String id, String webViewLink) {
    }
}

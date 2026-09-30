package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExport;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportFailedException;
import com.scrooge.crm.meetingcopilot.domain.generation.GoogleDocsExportNotConfiguredException;
import com.scrooge.crm.meetingcopilot.infrastructure.config.GoogleDocsProperties;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Mocks the HTTP boundary with {@link MockRestServiceServer}, same pattern as
 * {@link GoogleGmailExternalContextAdapterTest} - Google's real token and
 * Drive endpoints are never called in the automated suite, so a pass here is
 * evidence of the request shape we send, not of real Drive behaviour.
 */
class GoogleDriveDocsExportAdapterTest {

    private static final String UPLOAD_URL =
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,webViewLink";
    private static final String HTML = "<html><body><h1>Meeting Brief</h1></body></html>";

    private static GeneratedDocument document() {
        return GeneratedDocument.generate(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "body", Instant.parse("2026-01-15T09:00:00Z"));
    }

    private static GoogleDocsProperties enabled() {
        return new GoogleDocsProperties(true, "client-id", "client-secret", "refresh-token");
    }

    @Test
    void disabledThrowsNotConfiguredAndMakesNoNetworkCall() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GoogleDriveDocsExportAdapter adapter = new GoogleDriveDocsExportAdapter(
                builder, new GoogleDocsProperties(false, "client-id", "client-secret", "refresh-token"));

        assertThatThrownBy(() -> adapter.exportToGoogleDocs(document(), HTML))
                .isInstanceOf(GoogleDocsExportNotConfiguredException.class);
        server.verify();
    }

    @Test
    void enabledUploadsTheHtmlAsAGoogleDocAndReturnsItsLink() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(UPLOAD_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                // Spring serialises the parameter without a space; both forms are valid HTTP.
                .andExpect(header("Content-Type", startsWith("multipart/related;boundary=")))
                .andExpect(content().string(containsString("\"mimeType\":\"application/vnd.google-apps.document\"")))
                .andExpect(content().string(containsString("\"name\":\"MEETING BRIEF v1\"")))
                .andExpect(content().string(containsString(HTML)))
                .andRespond(withSuccess(
                        "{\"id\":\"doc-1\",\"webViewLink\":\"https://docs.google.com/document/d/doc-1/edit\"}",
                        MediaType.APPLICATION_JSON));

        GoogleDocsExport export = new GoogleDriveDocsExportAdapter(builder, enabled()).exportToGoogleDocs(document(), HTML);

        assertThat(export.url()).isEqualTo("https://docs.google.com/document/d/doc-1/edit");
        server.verify();
    }

    @Test
    void driveRejectingTheUploadBecomesAnExportFailure() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UPLOAD_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        GeneratedDocument document = document();
        assertThatThrownBy(() -> new GoogleDriveDocsExportAdapter(builder, enabled()).exportToGoogleDocs(document, HTML))
                .isInstanceOf(GoogleDocsExportFailedException.class)
                .extracting(e -> ((GoogleDocsExportFailedException) e).documentId())
                .isEqualTo(document.id());
    }

    @Test
    void aFailedTokenExchangeBecomesAnExportFailure() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://oauth2.googleapis.com/token")).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> new GoogleDriveDocsExportAdapter(builder, enabled()).exportToGoogleDocs(document(), HTML))
                .isInstanceOf(GoogleDocsExportFailedException.class);
    }

    @Test
    void driveReturningNoLinkBecomesAnExportFailureRatherThanAFakeSuccess() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UPLOAD_URL)).andRespond(withSuccess("{\"id\":\"doc-1\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new GoogleDriveDocsExportAdapter(builder, enabled()).exportToGoogleDocs(document(), HTML))
                .isInstanceOf(GoogleDocsExportFailedException.class);
    }
}

package com.scrooge.crm.transcription.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.transcription.domain.SpeechToTextPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The {@code tls} profile, as dev runs it: HTTPS from a PEM certificate and key given as text, as Secrets Manager hands
 * them over. A client that trusts that one certificate gets in; one that trusts only the public CAs is refused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"notetaker-transcription.token=it-bot-token"})
@ActiveProfiles("tls")
class TranscriptionTlsIT {

    static final String CERTIFICATE;
    static final String PRIVATE_KEY;

    static {
        try {
            Path dir = Files.createTempDirectory("transcription-tls");
            Path key = dir.resolve("key.pem");
            Path cert = dir.resolve("cert.pem");
            run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes",
                "-keyout", key.toString(), "-out", cert.toString(), "-days", "1", "-subj", "/CN=localhost",
                "-addext", "subjectAltName=DNS:localhost");
            CERTIFICATE = Files.readString(cert);
            PRIVATE_KEY = Files.readString(key);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("openssl is needed to make the test certificate", e);
        }
    }

    static void run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IOException(String.join(" ", command) + " failed: " + output);
        }
    }

    @DynamicPropertySource
    static void tls(DynamicPropertyRegistry registry) {
        registry.add("TLS_CERTIFICATE", () -> CERTIFICATE);
        registry.add("TLS_PRIVATE_KEY", () -> PRIVATE_KEY);
    }

    @LocalServerPort
    int port;

    @MockitoBean
    SpeechToTextPort speech;

    static HttpClient trusting(String certificate) throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("transcription", CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(certificate.getBytes(StandardCharsets.UTF_8))));
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(context).build();
    }

    @Test
    void answersOverHttpsToAClientThatTrustsItsCertificate() throws Exception {
        HttpResponse<String> health = trusting(CERTIFICATE).send(
            HttpRequest.newBuilder(URI.create("https://localhost:" + port + "/actuator/health")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).isEqualTo(200);

        // The token still guards transcription over HTTPS.
        HttpResponse<String> noToken = trusting(CERTIFICATE).send(
            HttpRequest.newBuilder(URI.create("https://localhost:" + port + "/v1/audio/transcriptions"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(noToken.statusCode()).isEqualTo(401);
    }

    @Test
    void aClientThatDoesNotTrustItsCertificateIsRefused() {
        assertThatThrownBy(() -> HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("https://localhost:" + port + "/actuator/health")).build(),
            HttpResponse.BodyHandlers.ofString()))
            .hasCauseInstanceOf(SSLHandshakeException.class);
    }
}

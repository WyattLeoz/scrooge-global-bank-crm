package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(classes = PublicOnboardingMultipartTest.Config.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"management.endpoint.health.group.readiness.include=readinessState", "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration"})
class PublicOnboardingMultipartTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({PublicOnboardingController.class, GlobalExceptionHandler.class, CorrelationIdFilter.class})
    static class Config {
        @org.springframework.context.annotation.Bean
        org.springframework.security.web.SecurityFilterChain security(
            org.springframework.security.config.annotation.web.builders.HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll()).build();
        }
    }

    @LocalServerPort int port;
    @MockitoBean ClientOnboardingService onboardingService;

    @Test
    void realParserAcceptsTwoMaximumPdfs() throws Exception {
        assertThat(upload(4_500_000, 4_500_000, 0).statusCode()).isEqualTo(202);
    }

    @Test
    void realParserRejectsOversizedPartWithSafeProblem() throws Exception {
        clearInvocations(onboardingService);
        var response = upload(4_500_001, 100, 0);
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).contains("upload-too-large", "4.5 MB", "3.75 MB");
        verifyNoInteractions(onboardingService);
    }

    @Test
    void realParserRejectsOversizedTotalWithSafeProblem() throws Exception {
        clearInvocations(onboardingService);
        var response = upload(4_500_000, 4_500_000, 1_100_000);
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).contains("upload-too-large");
        verifyNoInteractions(onboardingService);
    }

    private HttpResponse<String> upload(int idSize, int addressSize, int padding) throws Exception {
        String boundary = "synthetic-boundary";
        var body = new StringBuilder();
        body.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"idDocument\"; filename=\"id.pdf\"\r\nContent-Type: application/pdf\r\n\r\n");
        body.append("a".repeat(idSize));
        body.append("\r\n--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"addressDocument\"; filename=\"address.pdf\"\r\nContent-Type: application/pdf\r\n\r\n");
        body.append("b".repeat(addressSize));
        if (padding > 0) {
            body.append("\r\n--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"padding\"; filename=\"padding.pdf\"\r\nContent-Type: application/pdf\r\n\r\n");
            body.append("c".repeat(padding));
        }
        body.append("\r\n--").append(boundary).append("--\r\n");
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/public/onboarding/synthetic-token/documents"))
            .timeout(java.time.Duration.ofSeconds(30))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toString().getBytes(StandardCharsets.US_ASCII))).build();
        return HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build().send(request, HttpResponse.BodyHandlers.ofString());
    }
}

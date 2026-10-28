package com.scrooge.crm.clientmanagement.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingClientProfile;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicOnboardingController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class PublicOnboardingControllerTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    @MockitoBean
    ClientOnboardingService onboardingService;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("GET /api/v1/public/onboarding/{token} succeeds without auth and returns first name and requirements")
    void getOnboardingInfoSuccess() throws Exception {
        String token = "valid-magic-token-12345";
        UUID clientId = UUID.randomUUID();
        when(onboardingService.validateToken(token)).thenReturn(
            new OnboardingClientProfile(clientId, "Bob", "Smith", "bob.smith@example.com")
        );

        mockMvc.perform(get("/api/v1/public/onboarding/{token}", token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.firstName").value("Bob"))
            .andExpect(jsonPath("$.requirements.idDocument").exists())
            .andExpect(jsonPath("$.requirements.addressDocument").exists());
    }

    @Test
    @DisplayName("GET /api/v1/public/onboarding/{token} returns 400 when token is invalid or expired")
    void getOnboardingInfoInvalidToken() throws Exception {
        String token = "invalid-token";
        when(onboardingService.validateToken(token)).thenThrow(
            new IllegalArgumentException("Verification token is expired or has already been used")
        );

        mockMvc.perform(get("/api/v1/public/onboarding/{token}", token))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("malformed-request"));
    }

    @Test
    @DisplayName("POST /api/v1/public/onboarding/{token}/documents accepts multipart files and returns 202 Accepted")
    void submitDocumentsSuccess() throws Exception {
        String token = "valid-magic-token-12345";

        MockMultipartFile idDoc = new MockMultipartFile(
            "idDocument",
            "passport.pdf",
            "application/pdf",
            "fake-pdf-content".getBytes()
        );
        MockMultipartFile addrDoc = new MockMultipartFile(
            "addressDocument",
            "utility-bill.jpg",
            "image/jpeg",
            "fake-image-content".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/public/onboarding/{token}/documents", token)
                .file(idDoc)
                .file(addrDoc))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("PROCESSING"));
    }

    @Test
    @DisplayName("POST /api/v1/public/onboarding/{token}/documents returns 400 when validation fails")
    void submitDocumentsValidationFailure() throws Exception {
        String token = "valid-magic-token-12345";

        MockMultipartFile idDoc = new MockMultipartFile(
            "idDocument",
            "doc.exe",
            "application/x-msdownload",
            "fake-exe-content".getBytes()
        );
        MockMultipartFile addrDoc = new MockMultipartFile(
            "addressDocument",
            "bill.jpg",
            "image/jpeg",
            "fake-image-content".getBytes()
        );

        doThrow(new IllegalArgumentException("ID document has unsupported MIME type"))
            .when(onboardingService).submitDocuments(eq(token), any(), eq("application/x-msdownload"), any(), any(), any(), any());

        mockMvc.perform(multipart("/api/v1/public/onboarding/{token}/documents", token)
                .file(idDoc)
                .file(addrDoc))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("malformed-request"));
    }

    @Test
    @DisplayName("Arbitrary unauthenticated endpoints outside the 2 onboarding routes return 401 Unauthorized")
    void arbitraryUnauthenticatedRoutesAreUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/clients"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/public/other"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/public/onboarding/test-token"))
            .andExpect(status().isUnauthorized());
    }
}

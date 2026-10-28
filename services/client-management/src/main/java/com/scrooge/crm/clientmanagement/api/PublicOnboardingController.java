package com.scrooge.crm.clientmanagement.api;

import com.scrooge.crm.clientmanagement.api.dto.PublicOnboardingInfoResponse;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingClientProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/public/onboarding")
@Tag(name = "Public Onboarding", description = "Public client onboarding magic link and document submission")
public class PublicOnboardingController {

    private final ClientOnboardingService onboardingService;

    public PublicOnboardingController(ClientOnboardingService onboardingService) {
        this.onboardingService = onboardingService;
    }

    @GetMapping(path = "/{token}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Validate onboarding token and retrieve requirements",
               description = "Validates the magic link token and returns the client first name and document upload requirements.")
    public ResponseEntity<PublicOnboardingInfoResponse> getOnboardingInfo(@PathVariable("token") String token) {
        OnboardingClientProfile profile = onboardingService.validateToken(token);

        Map<String, String> requirements = new LinkedHashMap<>();
        requirements.put("idDocument", "Valid Singapore ID Card or Passport. Supported formats: PDF (up to 4.5MB), PNG, JPEG, WebP, GIF (up to 3.75MB).");
        requirements.put("addressDocument", "Utility bill, bank statement, or tenancy agreement issued within the past 3 months. Supported formats: PDF (up to 4.5MB), PNG, JPEG, WebP, GIF (up to 3.75MB).");

        return ResponseEntity.ok(new PublicOnboardingInfoResponse(profile.firstName(), requirements));
    }

    @PostMapping(path = "/{token}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Submit identity and proof of address documents",
               description = "Accepts multipart file uploads for identity and proof-of-address documents, securely stores them, and requests automated extraction.")
    public ResponseEntity<Map<String, String>> submitDocuments(
        @PathVariable("token") String token,
        @RequestParam("idDocument") MultipartFile idDocument,
        @RequestParam("addressDocument") MultipartFile addressDocument
    ) throws IOException {
        if (idDocument == null || idDocument.isEmpty()) {
            throw new IllegalArgumentException("idDocument is required and cannot be empty");
        }
        if (addressDocument == null || addressDocument.isEmpty()) {
            throw new IllegalArgumentException("addressDocument is required and cannot be empty");
        }

        onboardingService.submitDocuments(
            token,
            idDocument.getOriginalFilename() != null ? idDocument.getOriginalFilename() : "idDocument",
            idDocument.getContentType() != null ? idDocument.getContentType() : "application/octet-stream",
            idDocument.getBytes(),
            addressDocument.getOriginalFilename() != null ? addressDocument.getOriginalFilename() : "addressDocument",
            addressDocument.getContentType() != null ? addressDocument.getContentType() : "application/octet-stream",
            addressDocument.getBytes()
        );

        return ResponseEntity.accepted().body(Map.of(
            "status", "PROCESSING",
            "message", "Documents submitted successfully for auto-verification"
        ));
    }
}

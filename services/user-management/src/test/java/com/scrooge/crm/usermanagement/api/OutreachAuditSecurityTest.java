package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.usermanagement.domain.audit.*;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.infrastructure.security.CognitoAccessTokenValidator;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Signed machine tokens through the production chain, controller and canonical ingestion service. */
@WebMvcTest(AuditIngestionController.class)
@Import({SecurityConfig.class, AuditIngestionService.class, OutreachAuditSecurityTest.DecoderConfig.class})
@TestPropertySource(properties = "crm.service-auth.machine-clients.outreach-service=outreach-machine")
class OutreachAuditSecurityTest {
    private static final RSAKey KEY = key();
    @Autowired MockMvcTester mvc;
    @MockitoBean AuthorizationCheckService users;
    @MockitoBean CanonicalAuditStorePort store;
    @MockitoBean AuditOwnerPolicy owner;

    @TestConfiguration
    static class DecoderConfig {
        @Bean @Primary JwtDecoder signedDecoder(ServiceAuthProperties properties) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoAccessTokenValidator.forProperties(properties));
            return decoder;
        }
    }

    @BeforeEach
    void configureOwner() {
        when(owner.legalEntityId()).thenReturn("SG");
        when(owner.maxEncryptedPayloadBytes()).thenReturn(262144);
        when(store.deliver(any())).thenReturn(AuditDeliveryOutcome.ACCEPTED);
    }

    @Test
    void configuredMachineWithoutSessionClaimsIngestsAnEncryptedOutreachEvent() throws Exception {
        assertThat(post(token("outreach-machine", "user-management/audit-events.write"), "SG", "OUTREACH_ATTEMPT_LOGGED"))
                .hasStatus(HttpStatus.CREATED);
        var event = ArgumentCaptor.forClass(CanonicalAuditEvent.class);
        verify(store).deliver(event.capture());
        assertThat(event.getValue().sourceService()).isEqualTo(AuditSourceService.ENGAGEMENT_OUTREACH);
    }

    @Test
    void outreachMachineCannotBecomeAPublicApiUser() throws Exception {
        assertThat(mvc.get().uri("/api/v1/users").header("Authorization", "Bearer " +
                token("outreach-machine", "user-management/audit-events.write")).exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void wrongScopeClientSourceActionAndEntityFailClosed() throws Exception {
        assertThat(post(token("outreach-machine", "user-management/authorization.check"), "SG", "OUTREACH_ATTEMPT_LOGGED"))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(post(token("unknown", "user-management/audit-events.write"), "SG", "OUTREACH_ATTEMPT_LOGGED"))
                .hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(post(token("outreach-machine", "user-management/audit-events.write"), "OTHER", "OUTREACH_ATTEMPT_LOGGED"))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(post(token("outreach-machine", "user-management/audit-events.write"), "SG", "CLIENT_UPDATED"))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult post(String token, String entity, String action) {
        UUID id = UUID.randomUUID();
        return mvc.post().uri("/internal/v1/audit-events").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"schemaVersion":1,"eventId":"%s","idempotencyKey":"%s","legalEntityId":"%s",
                 "correlationId":"test-corr","actorId":"agent","clientId":"%s","action":"%s",
                 "outcome":"SUCCEEDED","occurredAt":"2026-10-20T00:00:00Z",
                 "encryptedPayload":{"keyId":"test-key","ciphertext":"AQIDBA=="}}
                """.formatted(id, id, entity, UUID.randomUUID(), action)).exchange();
    }

    private static RSAKey key() {
        try { return new RSAKeyGenerator(2048).generate(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String token(String client, String scope) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer("https://issuer.invalid/placeholder").subject(client)
                .expirationTime(Date.from(Instant.now().plusSeconds(300))).claim("token_use", "access")
                .claim("client_id", client).claim("scope", scope).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }
}

package com.scrooge.crm.clientmanagement.infrastructure.cognito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.clientmanagement.api.ClientAccessDecisionController;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecision;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessDecisionService;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.config.UserManagementProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Real RSA decoding, production validators/converter/filter chain, and the real decision controller. */
@WebMvcTest(ClientAccessDecisionController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, OutreachMachineSecurityTest.DecoderConfig.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties({CognitoProperties.class, UserManagementProperties.class})
@ActiveProfiles("test")
@TestPropertySource(properties = "crm.cognito.outreach-client-id=outreach-machine")
class OutreachMachineSecurityTest {
    private static final UUID CLIENT = UUID.randomUUID();
    private static final RSAKey KEY = key();
    @Autowired MockMvcTester mvc;
    @MockitoBean ClientAccessDecisionService decisions;
    @MockitoBean ClientOperationAuthorizationService users;
    @MockitoBean TransactionReadAuditRecorder audit;

    @TestConfiguration
    static class DecoderConfig {
        @Bean JwtDecoder jwtDecoder(CognitoProperties properties) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
            return decoder;
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void machineWithoutHumanClaimsCanRequestOnlyOutreachInItsEntity(String action) throws Exception {
        when(decisions.decide(any(), any(), any(), any())).thenAnswer(call -> ClientAccessDecision.allowed(
                call.getArgument(0), call.getArgument(2), call.getArgument(3), Instant.now()));
        var allowed = post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                action, "SG-TEST-ENTITY");
        assertThat(allowed).hasStatusOk();
        assertThat(allowed).bodyJson().extractingPath("$.action").asString().isEqualTo(action);
        assertThat(post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                "DELETE_ACCOUNT", "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                action, "OTHER")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RECORD_OUTREACH", "READ_OUTREACH_HISTORY"})
    void existingCallerKeepsAccountDecisionsButCannotAcquireOutreachActions(String action) throws Exception {
        when(decisions.decide(any(), any(), any(), any())).thenAnswer(call -> ClientAccessDecision.allowed(
                call.getArgument(0), call.getArgument(2), call.getArgument(3), Instant.now()));
        var original = SignedJWT.parse(token("test-frontend-client", "access", "client-management/internal.access", 300, KEY));
        var claims = new JWTClaimsSet.Builder(original.getJWTClaimsSet()).claim("origin_jti", "legacy-family")
                .claim("auth_time", Instant.now().getEpochSecond()).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        signed.sign(new RSASSASigner(KEY));
        assertThat(post(signed.serialize(), "READ_ACCOUNTS", "SG-TEST-ENTITY")).hasStatusOk();
        assertThat(post(signed.serialize(), action, "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void insufficientScopesUnknownClientsIdTokensAndExpiredOrInvalidSignaturesFail() throws Exception {
        assertThat(mvc.post().uri("/internal/v1/client-access-decisions").contentType(MediaType.APPLICATION_JSON)
                .content("{}").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(post(token("outreach-machine", "access", "clients.read", 300, KEY), "RECORD_OUTREACH", "SG-TEST-ENTITY"))
                .hasStatus(HttpStatus.FORBIDDEN);
        // The retired export's scope grants nothing on its own.
        assertThat(post(token("outreach-machine", "access", "client-management/outreach-facts.read", 300, KEY),
                "READ_OUTREACH_HISTORY", "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
        for (String token : new String[]{
                token("unknown", "access", "client-management/internal.access", 300, KEY),
                token("outreach-machine", "id", "client-management/internal.access", 300, KEY),
                token("outreach-machine", "access", "client-management/internal.access", -300, KEY),
                token("outreach-machine", "access", "client-management/internal.access", 300, key()),
                token("test-frontend-client", "access", "client-management/internal.access", 300, KEY)}) {
            assertThat(post(token, "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatus(HttpStatus.UNAUTHORIZED);
        }
        org.mockito.Mockito.verifyNoInteractions(decisions);
    }

    @Test
    void machineCannotCrossIntoPublicOrOtherInternalRoutesEvenWithExtraScopes() throws Exception {
        String token = "Bearer " + token("outreach-machine", "access", "client-management/internal.access "
                + "client-management/outreach-facts.read client-management/clients.read client-management/clients.write",
                300, KEY);
        String snapshots = "/internal/v1/outreach-client-snapshots";
        for (String path : new String[]{"/api/v1/clients", "/internal/v1/client-eligibility-checks",
                "/internal/v1/client-access-decisions", snapshots, snapshots + "/" + CLIENT, snapshots + "/" + CLIENT + "/clients"}) {
            assertThat(mvc.get().uri(path).header("Authorization", token).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        }
        for (String path : new String[]{"/internal/v1/promotion-transitions/test", "/internal/v1/client-eligibility-checks",
                snapshots}) {
            assertThat(mvc.post().uri(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                    .content("{}").exchange()).hasStatus(HttpStatus.FORBIDDEN);
        }
        org.mockito.Mockito.verifyNoInteractions(decisions);
    }

    @Test
    void aTokenFromAnUnlistedMachineClientCannotReachPromotionTransitions() throws Exception {
        String token = "Bearer " + token("transaction-service", "access", "client-management/internal.access", 300, KEY);
        assertThat(mvc.post().uri("/internal/v1/promotion-transitions/test").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult post(String token, String action, String entity) {
        return mvc.post().uri("/internal/v1/client-access-decisions").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"clientId":"%s","requestingActorId":"agent","legalEntityId":"%s","action":"%s"}
                """.formatted(CLIENT, entity, action)).exchange();
    }

    private static RSAKey key() {
        try { return new RSAKeyGenerator(2048).generate(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String token(String client, String use, String scope, long expiresIn, RSAKey key) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_TESTPOOL")
                .subject(client).expirationTime(Date.from(Instant.now().plusSeconds(expiresIn)))
                .claim("token_use", use).claim("client_id", client).claim("scope", scope).build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }
}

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
@WebMvcTest({ClientAccessDecisionController.class, com.scrooge.crm.clientmanagement.api.OutreachSnapshotController.class})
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
    @MockitoBean com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotService snapshots;

    @Test
    void signedMachineFactsTokenCanCaptureAndReadWithoutHumanClaimsOrInternalScope() throws Exception {
        var manifest = new com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot.Manifest(
                1, CLIENT, "SG-TEST-ENTITY", Instant.now(), Instant.now().plusSeconds(86400), 0);
        when(snapshots.create(any(), any())).thenReturn(
                new com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot.Created(manifest, false));
        when(snapshots.manifest(any(), any())).thenReturn(manifest);
        when(snapshots.page(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(
                new com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot.Page(1, CLIENT,
                    manifest.legalEntityId(), manifest.capturedAt(), manifest.expiresAt(), 0, java.util.List.of(), null));
        String token = token("outreach-machine", "access", "client-management/outreach-facts.read", 300, KEY);
        String base = "/internal/v1/outreach-client-snapshots";
        assertThat(mvc.post().uri(base).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{}").exchange()).hasStatus(HttpStatus.CREATED);
        assertThat(mvc.get().uri(base + "/" + CLIENT).header("Authorization", "Bearer " + token).exchange()).hasStatusOk();
        assertThat(mvc.get().uri(base + "/" + CLIENT + "/clients")
                .header("Authorization", "Bearer " + token).exchange()).hasStatusOk();
        // Facts permission cannot acquire a write access-decision permission.
        assertThat(post(token, "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void factsNamespaceDeniesLegacyHumansUnknownClientsAndMissingOrInvalidMachineTokens() throws Exception {
        String path = "/internal/v1/outreach-client-snapshots/" + CLIENT;
        assertThat(mvc.get().uri(path).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri(path).header("Authorization", "Bearer " + token("outreach-machine", "access",
                "client-management/internal.access", 300, KEY)).exchange()).hasStatus(HttpStatus.FORBIDDEN);
        var legacy = SignedJWT.parse(token("test-frontend-client", "access",
                "client-management/outreach-facts.read client-management/internal.access", 300, KEY));
        var claims = new JWTClaimsSet.Builder(legacy.getJWTClaimsSet()).claim("origin_jti", "legacy-family")
                .claim("auth_time", Instant.now().getEpochSecond()).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        signed.sign(new RSASSASigner(KEY));
        assertThat(mvc.get().uri(path).header("Authorization", "Bearer " + signed.serialize()).exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
        for (String invalid : new String[]{
                token("unknown", "access", "client-management/outreach-facts.read", 300, KEY),
                token("outreach-machine", "id", "client-management/outreach-facts.read", 300, KEY),
                token("outreach-machine", "access", "client-management/outreach-facts.read", -300, KEY),
                token("outreach-machine", "access", "client-management/outreach-facts.read", 300, key())}) {
            assertThat(mvc.get().uri(path).header("Authorization", "Bearer " + invalid).exchange())
                    .hasStatus(HttpStatus.UNAUTHORIZED);
        }
        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }

    @Test
    void exactFactsMethodsAndPathsCannotBeExpandedByExtraScopes() throws Exception {
        String token = token("outreach-machine", "access", "client-management/outreach-facts.read "
                + "client-management/internal.access client-management/clients.read", 300, KEY);
        String base = "/internal/v1/outreach-client-snapshots";
        for (String path : new String[]{base, base + "/" + CLIENT + "/other", base + "/bad-id", "/api/v1/clients",
                "/internal/v1/client-eligibility-checks"}) {
            assertThat(mvc.get().uri(path).header("Authorization", "Bearer " + token).exchange())
                    .hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(mvc.delete().uri(base + "/" + CLIENT).header("Authorization", "Bearer " + token).exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri(base + "/" + CLIENT).header("Authorization", "Bearer " + token).exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }

    @Test
    void factsErrorsRemainSafeAndCaptureRejectsCallerSuppliedFilters() throws Exception {
        String token = token("outreach-machine", "access", "client-management/outreach-facts.read", 300, KEY);
        String base = "/internal/v1/outreach-client-snapshots";
        assertThat(mvc.post().uri(base).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"legalEntityId\":\"foreign\"}").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
        when(snapshots.manifest(any(), any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                "sensitive SQL and private data must not escape"));
        var result = mvc.get().uri(base + "/" + CLIENT).header("Authorization", "Bearer " + token).exchange();
        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo("5");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("sensitive", "SQL", "private data");
    }


    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void expectedTransactionFailuresAreSanitizedForEverySnapshotRouteAndRetriesKeepTheKey(boolean timeout) throws Exception {
        RuntimeException failure = timeout
                ? new org.springframework.transaction.TransactionTimedOutException("sensitive timeout SQL jdbc:private password=hidden")
                : new org.springframework.transaction.CannotCreateTransactionException("sensitive connection jdbc:private password=hidden",
                    new java.sql.SQLException("nested secret detail"));
        String bearer = "Bearer " + token("outreach-machine", "access", "client-management/outreach-facts.read", 300, KEY);
        String base = "/internal/v1/outreach-client-snapshots";
        UUID key = UUID.randomUUID();
        var manifest = new com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot.Manifest(
                1, CLIENT, "SG-TEST-ENTITY", Instant.now(), Instant.now().plusSeconds(86400), 0);
        when(snapshots.create(any(), any())).thenThrow(failure).thenReturn(
                new com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshot.Created(manifest, false));
        when(snapshots.manifest(any(), any())).thenThrow(failure);
        when(snapshots.page(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenThrow(failure);
        var create = mvc.post().uri(base).header("Authorization", bearer)
                .header("X-Correlation-ID", "snapshot-availability-regression")
                .header("Idempotency-Key", key.toString()).contentType(MediaType.APPLICATION_JSON).content("{}").exchange();
        var get = mvc.get().uri(base + "/" + CLIENT).header("Authorization", bearer).exchange();
        var page = mvc.get().uri(base + "/" + CLIENT + "/clients").header("Authorization", bearer).exchange();
        for (var result : java.util.List.of(create, get, page)) {
            assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo("5");
            assertThat(result.getResponse().getHeader("Content-Type")).contains("application/problem+json");
            assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
            assertThat(result.getResponse().getContentAsString())
                    .contains("Snapshot storage is temporarily unavailable", "correlationId")
                    .doesNotContain("sensitive", "jdbc:", "password", "nested secret", "SQL");
        }
        assertThat(create.getResponse().getContentAsString()).contains("snapshot-availability-regression");
        assertThat(mvc.post().uri(base).header("Authorization", bearer).header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON).content("{}").exchange()).hasStatus(HttpStatus.CREATED);
        org.mockito.Mockito.verify(snapshots, org.mockito.Mockito.times(2)).create(any(), org.mockito.ArgumentMatchers.eq(key));
        // The local handler must not change an existing internal API's unexpected-error mapping.
        when(decisions.decide(any(), any(), any(), any())).thenThrow(failure);
        String decisionToken = token("outreach-machine", "access", "client-management/internal.access", 300, KEY);
        assertThat(post(decisionToken, "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void unexpectedTransactionErrorsAreNotReclassifiedAsAvailabilityFailures() throws Exception {
        when(snapshots.manifest(any(), any())).thenThrow(new org.springframework.transaction.IllegalTransactionStateException(
                "synthetic programming failure"));
        String bearer = "Bearer " + token("outreach-machine", "access", "client-management/outreach-facts.read", 300, KEY);
        var result = mvc.get().uri("/internal/v1/outreach-client-snapshots/" + CLIENT)
                .header("Authorization", bearer).exchange();
        assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(result.getResponse().getHeader("Retry-After")).isNull();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("synthetic programming failure");
    }

    @TestConfiguration
    static class DecoderConfig {
        @Bean JwtDecoder jwtDecoder(CognitoProperties properties) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoJwtConfig.tokenValidator(properties, Clock.systemUTC()));
            return decoder;
        }
    }

    @Test
    void machineWithoutHumanClaimsCanRequestOnlyOutreachInItsEntity() throws Exception {
        when(decisions.decide(any(), any(), any(), any())).thenAnswer(call -> ClientAccessDecision.allowed(
                call.getArgument(0), call.getArgument(2), call.getArgument(3), Instant.now()));
        assertThat(post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatusOk();
        assertThat(post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                "DELETE_ACCOUNT", "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(post(token("outreach-machine", "access", "client-management/internal.access", 300, KEY),
                "RECORD_OUTREACH", "OTHER")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void existingCallerKeepsAccountDecisionsButCannotAcquireTheNewOutreachAction() throws Exception {
        when(decisions.decide(any(), any(), any(), any())).thenAnswer(call -> ClientAccessDecision.allowed(
                call.getArgument(0), call.getArgument(2), call.getArgument(3), Instant.now()));
        var original = SignedJWT.parse(token("test-frontend-client", "access", "client-management/internal.access", 300, KEY));
        var claims = new JWTClaimsSet.Builder(original.getJWTClaimsSet()).claim("origin_jti", "legacy-family")
                .claim("auth_time", Instant.now().getEpochSecond()).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        signed.sign(new RSASSASigner(KEY));
        assertThat(post(signed.serialize(), "READ_ACCOUNTS", "SG-TEST-ENTITY")).hasStatusOk();
        assertThat(post(signed.serialize(), "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void insufficientScopesUnknownClientsIdTokensAndExpiredOrInvalidSignaturesFail() throws Exception {
        assertThat(post(token("outreach-machine", "access", "clients.read", 300, KEY), "RECORD_OUTREACH", "SG-TEST-ENTITY"))
                .hasStatus(HttpStatus.FORBIDDEN);
        for (String token : new String[]{
                token("unknown", "access", "client-management/internal.access", 300, KEY),
                token("outreach-machine", "id", "client-management/internal.access", 300, KEY),
                token("outreach-machine", "access", "client-management/internal.access", -300, KEY),
                token("outreach-machine", "access", "client-management/internal.access", 300, key()),
                token("test-frontend-client", "access", "client-management/internal.access", 300, KEY)}) {
            assertThat(post(token, "RECORD_OUTREACH", "SG-TEST-ENTITY")).hasStatus(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void machineCannotCrossIntoPublicOrOtherInternalRoutesEvenWithExtraScopes() throws Exception {
        String token = token("outreach-machine", "access",
                "client-management/internal.access client-management/clients.read client-management/clients.write", 300, KEY);
        assertThat(mvc.get().uri("/api/v1/clients").header("Authorization", "Bearer " + token).exchange())
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri("/internal/v1/promotion-transitions/test")
                .header("Authorization", "Bearer " + token).exchange()).hasStatus(HttpStatus.FORBIDDEN);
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

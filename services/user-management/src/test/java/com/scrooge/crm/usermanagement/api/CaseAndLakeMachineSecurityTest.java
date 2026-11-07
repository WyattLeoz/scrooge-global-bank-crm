package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOwnerPolicy;
import com.scrooge.crm.usermanagement.domain.audit.CanonicalAuditStorePort;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.infrastructure.security.CognitoAccessTokenValidator;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Smart Case Desk and the Ask the Lake agent ask "may this user act?" with their own machine
 * tokens, and that is all those tokens can do. Signed tokens through the production chain.
 */
@WebMvcTest({AuthorizationCheckController.class, AuditIngestionController.class})
@Import({SecurityConfig.class, AuditIngestionService.class, CaseAndLakeMachineSecurityTest.TestBeans.class})
@TestPropertySource(properties = {
        "crm.service-auth.machine-clients.case-service=case-machine",
        "crm.service-auth.machine-clients.lake-agent=lake-machine"})
class CaseAndLakeMachineSecurityTest {

    private static final RSAKey KEY = key();
    private static final String CHECK = "user-management/authorization.check";

    @Autowired MockMvcTester mvc;
    @MockitoBean AuthorizationCheckService users;
    @MockitoBean CanonicalAuditStorePort store;
    @MockitoBean AuditOwnerPolicy owner;

    @TestConfiguration
    static class TestBeans {
        @Bean @Primary JwtDecoder signedDecoder(ServiceAuthProperties properties) throws Exception {
            var decoder = NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(CognitoAccessTokenValidator.forProperties(properties));
            return decoder;
        }

        @Bean Clock clock() {
            return Clock.systemUTC();
        }

        @Bean MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Test
    void caseAndLakeMachinesMayAskForAnAuthorizationCheck() throws Exception {
        when(users.check(any(), any(), any(), any())).thenReturn(
                AuthorizationDecision.granted(UUID.randomUUID(), Role.AGENT, AccountStatus.ACTIVE));

        assertThat(check(token("case-machine", CHECK))).hasStatus(HttpStatus.OK)
                .bodyJson().extractingPath("$.granted").isEqualTo(true);
        assertThat(check(token("lake-machine", CHECK))).hasStatus(HttpStatus.OK);
    }

    @Test
    void theirTokensCannotWriteAuditOrActAsAUser() throws Exception {
        for (String client : new String[] {"case-machine", "lake-machine"}) {
            assertThat(mvc.post().uri("/internal/v1/audit-events").header("Authorization", "Bearer " + token(client, CHECK))
                    .contentType(MediaType.APPLICATION_JSON).content("{}").exchange())
                    .hasStatus(HttpStatus.FORBIDDEN);
            assertThat(mvc.get().uri("/api/v1/me").header("Authorization", "Bearer " + token(client, CHECK)).exchange())
                    .hasStatus(HttpStatus.FORBIDDEN);
        }
        verifyNoInteractions(store);
    }

    @Test
    void anUnknownMachineClientIsRefused() throws Exception {
        assertThat(check(token("some-other-machine", CHECK))).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(users);
    }

    private MvcTestResult check(String token) {
        return mvc.post().uri("/internal/v1/authorization-checks").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"subject":"user-sub","originJti":"family","authTime":"2026-11-02T00:00:00Z",
                 "activityEligible":true,"userInitiated":false}
                """).exchange();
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

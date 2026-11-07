package com.scrooge.crm.usermanagement.api;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.scrooge.crm.usermanagement.api.dto.AuthorizationCheckRequest;
import com.scrooge.crm.usermanagement.api.dto.AuthorizationCheckResponse;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.FirstSignInRehearsal;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.SmartLifecycle;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Warms the authorization check before the web server opens its port; {@link RefusedRequestWarmUp}
 * finishes the job just after it opens.
 *
 * <p>Every protected request in the CRM waits on this check, and callers give it 250 ms. A burst of
 * first sign-ins on a just-started service all wait for one-time setup on their first use: measured
 * locally ({@code AuthorizationBurstIT}), 105 at once all took over 250 ms, and after a single earlier
 * request none did. Client Management finds this service through Cloud Map, which sends traffic to
 * any running task with no health check, so delaying readiness alone would not keep requests off a
 * cold task.
 *
 * <p>Here, in-process: checks for a subject no user has (each reads, finds nothing and is refused,
 * writing nothing), a few complete first sign-ins that are rolled back ({@link FirstSignInRehearsal}),
 * and the JSON, validation and token-signature steps on throwaway values. The one call that leaves
 * the process asks the token decoder for Cognito's signing keys, which the first real request would
 * otherwise fetch.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "crm.authorization-check.warm-up.enabled", havingValue = "true")
class AuthorizationCheckWarmUp implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationCheckWarmUp.class);

    /** Before the web server, which starts at {@code Integer.MAX_VALUE - 2048}. */
    static final int PHASE = Integer.MAX_VALUE - 4096;

    /** The setup a first write does happens once, so a few rehearsals cover it. */
    private static final int REHEARSALS = 3;

    private final AuthorizationCheckService checks;
    private final FirstSignInRehearsal firstSignIns;
    private final JsonMapper json;
    private final Validator validator;
    private final ObjectProvider<JwtDecoder> decoder;
    private final Clock clock;
    private final int iterations;
    private final Duration limit;
    private volatile boolean running;

    AuthorizationCheckWarmUp(AuthorizationCheckService checks, FirstSignInRehearsal firstSignIns, JsonMapper json,
            Validator validator, ObjectProvider<JwtDecoder> decoder, Clock clock,
            @Value("${crm.authorization-check.warm-up.iterations:3000}") int iterations,
            @Value("${crm.authorization-check.warm-up.limit:30s}") Duration limit) {
        this.checks = checks;
        this.firstSignIns = firstSignIns;
        this.json = json;
        this.validator = validator;
        this.decoder = decoder;
        this.clock = clock;
        this.iterations = iterations;
        this.limit = limit;
    }

    @Override
    public void start() {
        long started = System.nanoTime();
        long deadline = started + limit.toNanos();
        int done = 0;
        try {
            fetchSigningKeys();
            Signatures signatures = new Signatures();
            while (done < iterations && System.nanoTime() < deadline) {
                once(signatures);
                done++;
            }
            int rehearsed = 0;
            while (rehearsed < REHEARSALS && System.nanoTime() < deadline) {
                firstSignIns.rehearse();
                rehearsed++;
            }
            log.info("Authorization check warm-up: {} checks and {} rolled-back first sign-ins in {} ms", done,
                    rehearsed, Duration.ofNanos(System.nanoTime() - started).toMillis());
        } catch (Exception failure) {
            // A warm-up is an optimisation: a failure here must never stop the service starting.
            log.warn("Authorization check warm-up stopped after {} checks: {}", done,
                    failure.getClass().getSimpleName());
        }
        running = true;
    }

    private void once(Signatures signatures) throws Exception {
        String unknown = "warm-up-" + UUID.randomUUID();
        Instant now = clock.instant();
        AuthorizationCheckRequest request = json.readValue("""
                {"subject":"%s","originJti":"%s","authTime":"%s","activityEligible":true,"userInitiated":false}
                """.formatted(unknown, unknown, now.minusSeconds(60)), AuthorizationCheckRequest.class);
        validator.validate(request);
        signatures.verify();
        AuthorizationDecision decision = checks.check(
                new SessionIdentity(request.subject(), request.originJti(), request.authTime()),
                new SessionActivity(request.activityEligible(), request.userInitiated()),
                CorrelationId.fresh());
        json.writeValueAsString(AuthorizationCheckResponse.from(decision, now));
    }

    /** The decoder caches Cognito's keys; asking it to decode anything fetches them. */
    private void fetchSigningKeys() {
        JwtDecoder jwt = decoder.getIfAvailable();
        if (jwt == null) {
            return;
        }
        try {
            jwt.decode(new Signatures().token());
        } catch (RuntimeException expected) {
            // Signed by a throwaway key, so it is always refused; the key set is cached either way.
        }
    }

    /** RS256 signing and verification on a throwaway key: the same code a machine token's check runs. */
    private static final class Signatures {

        private final RSAKey key;
        private final RSASSAVerifier verifier;
        private final SignedJWT token;

        Signatures() {
            try {
                key = new RSAKeyGenerator(2048).keyID("warm-up").generate();
                verifier = new RSASSAVerifier(key.toRSAPublicKey());
                token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("warm-up").build(),
                        new JWTClaimsSet.Builder().subject("warm-up").expirationTime(Date.from(Instant.now()
                                .plusSeconds(60))).build());
                token.sign(new RSASSASigner(key));
            } catch (com.nimbusds.jose.JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        String token() {
            return token.serialize();
        }

        void verify() throws Exception {
            SignedJWT.parse(token.serialize()).verify(verifier);
        }
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}

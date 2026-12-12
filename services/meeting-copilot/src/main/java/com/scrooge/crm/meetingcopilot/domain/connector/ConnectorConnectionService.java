package com.scrooge.crm.meetingcopilot.domain.connector;

import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventOutcome;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.RefreshedAccess;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorAuthorizationPort.TokenGrant;
import com.scrooge.crm.meetingcopilot.domain.connector.CredentialCipherPort.Encrypted;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns an Agent's connections to Gmail, Calendar and Zoom: the OAuth handshake that creates one,
 * the stored (encrypted) credential, and the short-lived access tokens minted from it.
 *
 * <p><b>The handshake is hardened against forgery and replay.</b> {@link #begin} mints three independent
 * 256-bit random values: the {@code state} that travels through the provider, a {@code binding} value
 * that is set as an HttpOnly cookie in the Agent's own browser, and a PKCE verifier that never leaves the
 * server. Only hashes of the first two are stored. {@link #complete} burns the state with one atomic
 * UPDATE <em>before</em> checking anything else, so a replayed, expired, double-submitted or raced
 * callback can never complete a second handshake - and a callback from a different browser (wrong
 * binding), for a different provider, or with a code the provider rejects fails, with the state already
 * spent. Every failure looks the same to the caller.
 *
 * <p>The methods that make HTTP calls to the provider are deliberately not {@code @Transactional}
 * wholesale: a runtime exception crossing a transactional proxy would mark an enclosing transaction
 * rollback-only, and callers (a chat turn gathering context) catch these exceptions and carry on.
 *
 * <p>ponytail: refresh serialisation is per process. A provider that rotates its refresh token on every
 * refresh would make two racing refreshes look like a revocation, so running more than one instance needs
 * a database row lock around {@link #accessToken}; until then,
 * one instance.
 */
@Service
public class ConnectorConnectionService {

    private static final Logger log = LoggerFactory.getLogger(ConnectorConnectionService.class);

    /** How long an Agent has to finish the provider's consent screen. */
    public static final Duration HANDSHAKE_LIFETIME = Duration.ofMinutes(10);
    private static final Duration HANDSHAKE_RETENTION = Duration.ofDays(1);
    private static final Duration ACCESS_TOKEN_MARGIN = Duration.ofSeconds(60);
    private static final int RANDOM_BYTES = 32; // 256 bits

    private final Clock clock;
    private final ConnectorAuthorizationPort authorization;
    private final CredentialCipherPort cipher;
    private final ConnectorCredentialRepository credentials;
    private final ConnectorOAuthStateRepository states;
    private final CopilotEventService auditEvents;
    private final SecureRandom random = new SecureRandom();

    private final ConcurrentMap<CacheKey, CachedAccess> accessTokens = new ConcurrentHashMap<>();
    private final ConcurrentMap<CacheKey, Object> refreshLocks = new ConcurrentHashMap<>();

    private record CacheKey(UUID agentId, ConnectorProvider provider) {
    }

    private record CachedAccess(String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "CachedAccess[token=<redacted>, expiresAt=" + expiresAt + "]";
        }
    }

    /** What the caller needs to send the Agent to the provider; {@code bindingToken} is the secret for the cookie. */
    public record Handshake(URI authorizationUrl, String bindingToken, Duration lifetime) {

        @Override
        public String toString() {
            return "Handshake[authorizationUrl=<redacted>, bindingToken=<redacted>, lifetime=" + lifetime + "]";
        }
    }

    /** Why a callback did not connect. The distinction is only made after the handshake itself has been proven genuine. */
    public enum Failure {
        NONE,
        REJECTED,
        PERMISSION_MISSING
    }

    /** {@code provider} is null when the handshake could not even be identified. */
    public record Completion(ConnectorProvider provider, Failure failure) {

        public boolean connected() {
            return failure == Failure.NONE;
        }
    }

    public ConnectorConnectionService(
            Clock clock, ConnectorAuthorizationPort authorization, CredentialCipherPort cipher,
            ConnectorCredentialRepository credentials, ConnectorOAuthStateRepository states, CopilotEventService auditEvents) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.states = Objects.requireNonNull(states, "states");
        this.auditEvents = Objects.requireNonNull(auditEvents, "auditEvents");
    }

    /**
     * Starts connecting {@code provider} for {@code agentId}.
     *
     * @throws ConnectorException.NotConfiguredException if this deployment has no OAuth client for the provider
     */
    @Transactional
    public Handshake begin(UUID agentId, ConnectorProvider provider) {
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(provider, "provider");
        if (!authorization.isConfigured(provider)) {
            throw new ConnectorException.NotConfiguredException(provider);
        }
        Instant now = clock.instant();
        states.deleteExpiredBefore(now.minus(HANDSHAKE_RETENTION));

        String state = randomToken();
        String binding = randomToken();
        String verifier = randomToken();
        Encrypted sealedVerifier = cipher.encrypt(verifier);
        states.save(ConnectorOAuthState.issue(
                UUID.randomUUID(), sha256Hex(state), agentId, provider, sha256Hex(binding),
                sealedVerifier.ciphertext(), sealedVerifier.keyId(), now, now.plus(HANDSHAKE_LIFETIME)));
        auditEvents.recordAccountEvent(agentId, "CONNECTOR_CONNECT_STARTED", CopilotEventOutcome.SUCCEEDED, provider.id());
        return new Handshake(authorization.authorizationUrl(provider, state, pkceChallenge(verifier)), binding, HANDSHAKE_LIFETIME);
    }

    /**
     * Finishes a handshake from the provider's redirect. Never throws for a bad callback: it returns a
     * failed {@link Completion}, and the caller must not reveal which check failed.
     */
    @Transactional
    public Completion complete(String state, String bindingToken, ConnectorProvider.Family family, String code) {
        if (isBlank(state) || family == null) {
            return new Completion(null, Failure.REJECTED);
        }
        String stateHash = sha256Hex(state);
        // Burn the state first. Anything after this point can fail and the state is still spent.
        if (states.consume(stateHash, clock.instant()) != 1) {
            log.debug("connector callback with an unknown, used or expired state");
            return new Completion(null, Failure.REJECTED);
        }
        ConnectorOAuthState handshake = states.findByStateHash(stateHash).orElse(null);
        if (handshake == null) {
            return new Completion(null, Failure.REJECTED);
        }
        UUID agentId = handshake.agentId();
        ConnectorProvider provider = handshake.provider();
        try {
            // A missing code means the provider sent an error (e.g. the Agent pressed Cancel): the state is
            // already burned above, and there is nothing to exchange.
            if (isBlank(code)) {
                return failed(agentId, provider, "the provider returned no code", Failure.REJECTED);
            }
            if (isBlank(bindingToken) || !MessageDigest.isEqual(
                    handshake.bindingHash().getBytes(StandardCharsets.UTF_8), sha256Hex(bindingToken).getBytes(StandardCharsets.UTF_8))) {
                return failed(agentId, provider, "browser binding did not match", Failure.REJECTED);
            }
            if (provider.family() != family) {
                return failed(agentId, provider, "callback for a different provider", Failure.REJECTED);
            }
            String verifier = cipher.decrypt(handshake.codeVerifierEncrypted(), handshake.keyId());
            TokenGrant grant = authorization.exchangeCode(provider, code, verifier);
            store(agentId, provider, grant);
            auditEvents.recordAccountEvent(agentId, "CONNECTOR_CONNECTED", CopilotEventOutcome.SUCCEEDED, provider.id());
            return new Completion(provider, Failure.NONE);
        } catch (ConnectorException.PermissionMissingException e) {
            return failed(agentId, provider, "permission withheld", Failure.PERMISSION_MISSING);
        } catch (RuntimeException e) {
            return failed(agentId, provider, e.getClass().getSimpleName(), Failure.REJECTED);
        }
    }

    private Completion failed(UUID agentId, ConnectorProvider provider, String reason, Failure failure) {
        auditEvents.recordAccountEvent(agentId, "CONNECTOR_CONNECT_FAILED", CopilotEventOutcome.FAILED, provider.id() + ": " + reason);
        return new Completion(provider, failure);
    }

    private void store(UUID agentId, ConnectorProvider provider, TokenGrant grant) {
        credentials.lockSlot(agentId + ":" + provider.name()); // serialise concurrent connects of the same slot
        Encrypted sealed = cipher.encrypt(grant.refreshToken());
        String scopes = grant.grantedScopes().stream().sorted().collect(Collectors.joining(" "));
        Instant now = clock.instant();
        credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, provider).ifPresentOrElse(
                existing -> existing.reconnect(sealed.ciphertext(), sealed.keyId(), scopes, grant.accountLabel(), now),
                () -> credentials.save(ConnectorCredential.connect(
                        UUID.randomUUID(), agentId, provider, sealed.ciphertext(), sealed.keyId(), scopes, grant.accountLabel(), now)));
        accessTokens.remove(new CacheKey(agentId, provider));
    }

    /** How each source looks to this Agent - nothing secret. */
    public List<ConnectorView> status(UUID agentId) {
        Objects.requireNonNull(agentId, "agentId");
        Map<ConnectorProvider, ConnectorCredential> live = credentials.findByAgentIdAndDisconnectedAtIsNull(agentId).stream()
                .collect(Collectors.toMap(ConnectorCredential::provider, Function.identity()));
        return Arrays.stream(ConnectorProvider.values()).map(provider -> {
            ConnectorCredential credential = live.get(provider);
            if (credential == null) {
                return new ConnectorView(provider,
                        authorization.isConfigured(provider) ? ConnectorView.State.NOT_CONNECTED : ConnectorView.State.NOT_CONFIGURED,
                        null, null, null);
            }
            return new ConnectorView(provider,
                    credential.status() == ConnectorStatus.CONNECTED ? ConnectorView.State.CONNECTED : ConnectorView.State.NEEDS_REAUTH,
                    credential.accountLabel(), credential.connectedAt(), credential.lastUsedAt());
        }).toList();
    }

    /**
     * Whether this Agent has a saved connection for {@code provider}, in any state. A connection that needs
     * reconnecting still counts, so the model is offered the source and is told it needs reconnecting
     * instead of being told it was never connected.
     */
    public boolean hasConnection(UUID agentId, ConnectorProvider provider) {
        return credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, provider).isPresent();
    }

    /**
     * The account this Agent connected {@code provider} as (the Google address, for Gmail and Calendar),
     * or empty if there is no live connection or the provider gave no label. It is looked up by
     * Agent, so one Agent never sees another's account. Used to open a source's link in the right account.
     */
    public Optional<String> accountLabel(UUID agentId, ConnectorProvider provider) {
        return credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, provider)
                .map(ConnectorCredential::accountLabel)
                .filter(label -> !label.isBlank());
    }

    /**
     * Disconnects: asks the provider to revoke the grant (best effort) and soft-deletes the credential
     * either way. Returns whether the provider confirmed the revocation.
     */
    @Transactional
    public boolean disconnect(UUID agentId, ConnectorProvider provider) {
        ConnectorCredential credential = credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, provider).orElse(null);
        if (credential == null) {
            return true; // already disconnected: nothing to revoke
        }
        boolean revoked = true;
        try {
            authorization.revoke(provider, cipher.decrypt(credential.refreshTokenEncrypted(), credential.keyId()));
        } catch (RuntimeException e) {
            revoked = false;
            log.warn("connector revocation not confirmed: {} ({})", provider.id(), e.getClass().getSimpleName());
        }
        credential.disconnect(clock.instant());
        credentials.save(credential);
        accessTokens.remove(new CacheKey(agentId, provider));
        auditEvents.recordAccountEvent(agentId, "CONNECTOR_DISCONNECTED", CopilotEventOutcome.SUCCEEDED,
                provider.id() + (revoked ? ": revoked at provider" : ": revocation not confirmed"));
        return revoked;
    }

    /**
     * A usable access token for this Agent's connection, refreshed as needed. This is the only way a
     * connector adapter obtains a credential, and it is keyed by the calling Agent - there is no way to ask
     * for someone else's.
     *
     * @throws SourceUnavailableException NOT_CONNECTED, NEEDS_REAUTH (the provider refused the saved
     *         permission; the credential is marked so and the Agent asked to reconnect), or the provider's
     *         own failure (rate limit, timeout, error)
     */
    public String accessToken(UUID agentId, ConnectorProvider provider) {
        ConnectorCredential credential = credentials.findByAgentIdAndProviderAndDisconnectedAtIsNull(agentId, provider)
                .orElseThrow(() -> new SourceUnavailableException(Reason.NOT_CONNECTED, provider.id() + " is not connected"));
        if (credential.status() == ConnectorStatus.NEEDS_REAUTH) {
            throw new SourceUnavailableException(Reason.NEEDS_REAUTH, provider.id() + " needs reconnecting");
        }
        CacheKey key = new CacheKey(agentId, provider);
        String cached = freshCached(key);
        if (cached != null) {
            return cached;
        }
        // One refresh at a time per connection: a rotating refresh token is single-use, so two
        // racing refreshes would make the loser look "revoked".
        synchronized (refreshLocks.computeIfAbsent(key, k -> new Object())) {
            cached = freshCached(key);
            if (cached != null) {
                return cached;
            }
            RefreshedAccess refreshed;
            try {
                refreshed = authorization.refresh(provider, cipher.decrypt(credential.refreshTokenEncrypted(), credential.keyId()));
            } catch (ConnectorException.RevokedException e) {
                credential.markNeedsReauth();
                credentials.save(credential);
                accessTokens.remove(key);
                auditEvents.recordAccountEvent(agentId, "CONNECTOR_NEEDS_REAUTH", CopilotEventOutcome.FAILED, provider.id());
                throw new SourceUnavailableException(Reason.NEEDS_REAUTH, provider.id() + " refused the saved permission", e);
            }
            Instant now = clock.instant();
            if (refreshed.rotatedRefreshToken() != null) {
                Encrypted sealed = cipher.encrypt(refreshed.rotatedRefreshToken());
                credential.rotateRefreshToken(sealed.ciphertext(), sealed.keyId());
            }
            credential.recordUse(now);
            credentials.save(credential);
            accessTokens.put(key, new CachedAccess(refreshed.accessToken(), refreshed.expiresAt()));
            return refreshed.accessToken();
        }
    }

    private String freshCached(CacheKey key) {
        CachedAccess cached = accessTokens.get(key);
        return cached != null && clock.instant().isBefore(cached.expiresAt().minus(ACCESS_TOKEN_MARGIN)) ? cached.token() : null;
    }

    private String randomToken() {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String pkceChallenge(String verifier) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
    }

    private static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256(value));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

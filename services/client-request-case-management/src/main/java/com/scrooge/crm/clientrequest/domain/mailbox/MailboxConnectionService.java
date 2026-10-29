package com.scrooge.crm.clientrequest.domain.mailbox;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An agent's connection to their own Gmail: the OAuth handshake that creates it, the sealed refresh
 * token, and the short-lived access tokens minted from it.
 *
 * <p>The handshake needs three independent secrets to line up: the one-time {@code state} that travels
 * through Google, a binding value set as an HttpOnly cookie in the browser that started it, and a PKCE
 * verifier that never leaves the server. Only hashes of the first two are stored. The state is spent
 * with one atomic update before anything else is checked, so a replayed or raced callback can never
 * complete twice, and every failure looks the same to the caller.
 *
 * <p>Access tokens are cached per process; refreshes are serialised per agent. One instance is assumed
 * until a database row lock replaces that.
 */
@Service
public class MailboxConnectionService {

    private static final Logger log = LoggerFactory.getLogger(MailboxConnectionService.class);

    public static final Duration HANDSHAKE_LIFETIME = Duration.ofMinutes(10);
    private static final Duration HANDSHAKE_RETENTION = Duration.ofDays(1);
    private static final Duration ACCESS_TOKEN_MARGIN = Duration.ofSeconds(60);
    private static final int RANDOM_BYTES = 32;

    private final Clock clock;
    private final MailboxAuthorizationPort authorization;
    private final CredentialCipherPort cipher;
    private final MailboxConnectionRepository connections;
    private final MailboxOAuthStateRepository states;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentMap<String, CachedAccess> accessTokens = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Object> refreshLocks = new ConcurrentHashMap<>();

    public MailboxConnectionService(Clock clock, MailboxAuthorizationPort authorization, CredentialCipherPort cipher,
                                    MailboxConnectionRepository connections, MailboxOAuthStateRepository states) {
        this.clock = clock;
        this.authorization = authorization;
        this.cipher = cipher;
        this.connections = connections;
        this.states = states;
    }

    public enum State {
        NOT_CONFIGURED,
        NOT_CONNECTED,
        CONNECTED,
        NEEDS_REAUTH
    }

    public record Status(State state, String emailAddress, Instant connectedAt, Instant lastFetchedAt) {
    }

    /** {@code bindingToken} is the secret for the browser cookie. */
    public record Handshake(URI authorizationUrl, String bindingToken, Duration lifetime) {

        @Override
        public String toString() {
            return "Handshake[<redacted>]";
        }
    }

    private record CachedAccess(String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "CachedAccess[<redacted>]";
        }
    }

    public boolean isConfigured() {
        return authorization.isConfigured() && cipher.isConfigured();
    }

    public URI landingUrl(boolean connected) {
        return authorization.landingUrl(connected);
    }

    @Transactional(readOnly = true)
    public Status status(String agentId) {
        Optional<MailboxConnection> live = connections.findByAgentIdAndDisconnectedAtIsNull(agentId);
        if (live.isEmpty()) {
            return new Status(isConfigured() ? State.NOT_CONNECTED : State.NOT_CONFIGURED, null, null, null);
        }
        MailboxConnection connection = live.get();
        return new Status(connection.needsReauth() ? State.NEEDS_REAUTH : State.CONNECTED,
            connection.emailAddress(), connection.connectedAt(), connection.lastFetchedAt());
    }

    @Transactional
    public Handshake begin(String agentId) {
        if (!isConfigured()) {
            throw new MailboxException.NotConfigured();
        }
        Instant now = clock.instant();
        states.deleteExpiredBefore(now.minus(HANDSHAKE_RETENTION));
        String state = randomToken();
        String binding = randomToken();
        String verifier = randomToken();
        states.save(new MailboxOAuthState(sha256Hex(state), agentId, sha256Hex(binding), cipher.encrypt(verifier),
            now, now.plus(HANDSHAKE_LIFETIME)));
        return new Handshake(authorization.authorizationUrl(state, pkceChallenge(verifier)), binding, HANDSHAKE_LIFETIME);
    }

    /** Finishes a handshake from Google's redirect. Never throws for a bad callback; returns false instead. */
    @Transactional
    public boolean complete(String state, String bindingToken, String code) {
        if (isBlank(state)) {
            return false;
        }
        String stateHash = sha256Hex(state);
        if (states.consume(stateHash, clock.instant()) != 1) {
            return false;
        }
        MailboxOAuthState handshake = states.findByStateHash(stateHash).orElse(null);
        if (handshake == null || isBlank(code) || isBlank(bindingToken)) {
            return false;
        }
        if (!MessageDigest.isEqual(handshake.bindingHash().getBytes(StandardCharsets.UTF_8),
            sha256Hex(bindingToken).getBytes(StandardCharsets.UTF_8))) {
            log.info("gmail callback from a browser that did not start the handshake");
            return false;
        }
        try {
            String verifier = cipher.decrypt(handshake.codeVerifierEncrypted(), handshake.keyId());
            MailboxAuthorizationPort.Grant grant = authorization.exchangeCode(code, verifier);
            store(handshake.agentId(), grant);
            return true;
        } catch (RuntimeException e) {
            log.info("gmail connect failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void store(String agentId, MailboxAuthorizationPort.Grant grant) {
        CredentialCipherPort.Encrypted sealed = cipher.encrypt(grant.refreshToken());
        String scopes = grant.grantedScopes().stream().sorted().collect(Collectors.joining(" "));
        Instant now = clock.instant();
        connections.findByAgentIdAndDisconnectedAtIsNull(agentId).ifPresentOrElse(
            existing -> existing.reconnect(grant.emailAddress(), sealed, scopes, now),
            () -> connections.save(MailboxConnection.connect(agentId, grant.emailAddress(), sealed, scopes, now)));
        accessTokens.remove(agentId);
    }

    @Transactional
    public void disconnect(String agentId) {
        MailboxConnection connection = connections.findByAgentIdAndDisconnectedAtIsNull(agentId).orElse(null);
        if (connection == null) {
            return;
        }
        try {
            authorization.revoke(cipher.decrypt(connection.refreshTokenEncrypted(), connection.keyId()));
        } catch (RuntimeException e) {
            log.warn("gmail revocation not confirmed: {}", e.getClass().getSimpleName());
        }
        connection.disconnect(clock.instant());
        accessTokens.remove(agentId);
    }

    @Transactional
    public void recordFetch(String agentId) {
        connections.findByAgentIdAndDisconnectedAtIsNull(agentId).ifPresent(connection -> connection.recordFetch(clock.instant()));
    }

    /** Whether the agent's live connection holds this Google permission. */
    @Transactional(readOnly = true)
    public boolean hasScope(String agentId, String scope) {
        return connections.findByAgentIdAndDisconnectedAtIsNull(agentId)
            .map(connection -> !connection.needsReauth() && connection.hasScope(scope)).orElse(false);
    }

    /** The address the agent connected, used as the From of replies. */
    @Transactional(readOnly = true)
    public Optional<String> emailAddress(String agentId) {
        return connections.findByAgentIdAndDisconnectedAtIsNull(agentId).map(MailboxConnection::emailAddress);
    }

    /**
     * A usable access token for this agent's own Gmail, refreshed as needed. Keyed by the calling agent;
     * there is no way to ask for anyone else's.
     */
    @Transactional(noRollbackFor = MailboxException.Revoked.class)
    public String accessToken(String agentId) {
        MailboxConnection connection = connections.findByAgentIdAndDisconnectedAtIsNull(agentId)
            .orElseThrow(MailboxException.NotConnected::new);
        if (connection.needsReauth()) {
            throw new MailboxException.Revoked(null);
        }
        String cached = freshCached(agentId);
        if (cached != null) {
            return cached;
        }
        synchronized (refreshLocks.computeIfAbsent(agentId, key -> new Object())) {
            cached = freshCached(agentId);
            if (cached != null) {
                return cached;
            }
            MailboxAuthorizationPort.Access access;
            try {
                access = authorization.refresh(cipher.decrypt(connection.refreshTokenEncrypted(), connection.keyId()));
            } catch (MailboxException.Revoked e) {
                // Recorded even though the caller's request fails, so the agent is asked to reconnect.
                connection.markNeedsReauth();
                connections.saveAndFlush(connection);
                accessTokens.remove(agentId);
                throw e;
            }
            if (access.rotatedRefreshToken() != null) {
                connection.rotate(cipher.encrypt(access.rotatedRefreshToken()));
            }
            accessTokens.put(agentId, new CachedAccess(access.accessToken(), access.expiresAt()));
            return access.accessToken();
        }
    }

    private String freshCached(String agentId) {
        CachedAccess cached = accessTokens.get(agentId);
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

package com.scrooge.crm.meetingcopilot.domain.connector;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One Agent's saved permission to read one source. Holds only the <em>encrypted</em> refresh token:
 * the plaintext exists in memory for the length of a refresh call and nowhere else, and this class has
 * no accessor that returns it and no {@code toString} that could print it.
 *
 * <p>Soft-deleted on disconnect ({@code disconnected_at}); the database allows one live row per Agent
 * and provider.
 */
@Entity
@Table(name = "connector_credential")
public class ConnectorCredential {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private UUID agentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 30, updatable = false)
    private ConnectorProvider provider;

    @Column(name = "refresh_token_enc", nullable = false)
    private String refreshTokenEncrypted;

    @Column(name = "key_id", nullable = false, length = 64)
    private String keyId;

    @Column(name = "granted_scopes", nullable = false)
    private String grantedScopes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ConnectorStatus status;

    // Nullable: a best-effort "connected as" label; not every provider gives one cheaply.
    @Column(name = "account_label", length = 255)
    private String accountLabel;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    // Nullable: not used yet.
    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    // Nullable: null means live; set on disconnect (soft delete).
    @Column(name = "disconnected_at")
    private Instant disconnectedAt;

    /** For JPA only. */
    protected ConnectorCredential() {
    }

    private ConnectorCredential(
            UUID id, UUID agentId, ConnectorProvider provider, String refreshTokenEncrypted, String keyId,
            String grantedScopes, String accountLabel, Instant now) {
        this.id = Objects.requireNonNull(id, "id");
        this.agentId = Objects.requireNonNull(agentId, "agentId");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.refreshTokenEncrypted = Objects.requireNonNull(refreshTokenEncrypted, "refreshTokenEncrypted");
        this.keyId = Objects.requireNonNull(keyId, "keyId");
        this.grantedScopes = Objects.requireNonNull(grantedScopes, "grantedScopes");
        this.accountLabel = accountLabel;
        this.status = ConnectorStatus.CONNECTED;
        this.connectedAt = Objects.requireNonNull(now, "now");
    }

    public static ConnectorCredential connect(
            UUID id, UUID agentId, ConnectorProvider provider, String refreshTokenEncrypted, String keyId,
            String grantedScopes, String accountLabel, Instant now) {
        return new ConnectorCredential(id, agentId, provider, refreshTokenEncrypted, keyId, grantedScopes, accountLabel, now);
    }

    /** The Agent connected again (typically after NEEDS_REAUTH): fresh token, usable again. */
    public void reconnect(String refreshTokenEncrypted, String keyId, String grantedScopes, String accountLabel, Instant now) {
        this.refreshTokenEncrypted = Objects.requireNonNull(refreshTokenEncrypted, "refreshTokenEncrypted");
        this.keyId = Objects.requireNonNull(keyId, "keyId");
        this.grantedScopes = Objects.requireNonNull(grantedScopes, "grantedScopes");
        this.accountLabel = accountLabel;
        this.status = ConnectorStatus.CONNECTED;
        this.connectedAt = Objects.requireNonNull(now, "now");
    }

    /** Some providers hand out a new refresh token on every refresh and invalidate the old one. */
    public void rotateRefreshToken(String refreshTokenEncrypted, String keyId) {
        this.refreshTokenEncrypted = Objects.requireNonNull(refreshTokenEncrypted, "refreshTokenEncrypted");
        this.keyId = Objects.requireNonNull(keyId, "keyId");
    }

    public void markNeedsReauth() {
        this.status = ConnectorStatus.NEEDS_REAUTH;
    }

    public void recordUse(Instant now) {
        this.lastUsedAt = Objects.requireNonNull(now, "now");
    }

    public void disconnect(Instant now) {
        this.disconnectedAt = Objects.requireNonNull(now, "now");
    }

    public UUID id() {
        return id;
    }

    public UUID agentId() {
        return agentId;
    }

    public ConnectorProvider provider() {
        return provider;
    }

    /** Ciphertext only; decrypt through {@link CredentialCipherPort}. */
    public String refreshTokenEncrypted() {
        return refreshTokenEncrypted;
    }

    public String keyId() {
        return keyId;
    }

    public String grantedScopes() {
        return grantedScopes;
    }

    public ConnectorStatus status() {
        return status;
    }

    public String accountLabel() {
        return accountLabel;
    }

    public Instant connectedAt() {
        return connectedAt;
    }

    public Instant lastUsedAt() {
        return lastUsedAt;
    }

    public Instant disconnectedAt() {
        return disconnectedAt;
    }
}

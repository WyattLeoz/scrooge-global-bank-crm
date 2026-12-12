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
 * One OAuth handshake in flight. Stores only hashes of the two random values that protect it (the
 * {@code state} in the provider redirect and the value in the binding cookie), the PKCE verifier
 * encrypted, and an expiry. It is consumed by one atomic UPDATE (see
 * {@link ConnectorOAuthStateRepository#consume}), so a state can finish a handshake exactly once.
 */
@Entity
@Table(name = "connector_oauth_state")
public class ConnectorOAuthState {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "state_hash", nullable = false, updatable = false, length = 64)
    private String stateHash;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private UUID agentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, updatable = false, length = 30)
    private ConnectorProvider provider;

    @Column(name = "binding_hash", nullable = false, updatable = false, length = 64)
    private String bindingHash;

    @Column(name = "code_verifier_enc", nullable = false, updatable = false)
    private String codeVerifierEncrypted;

    @Column(name = "key_id", nullable = false, updatable = false, length = 64)
    private String keyId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    // Nullable: null means not yet used. Written only by the repository's atomic consume query.
    @Column(name = "consumed_at", insertable = false, updatable = false)
    private Instant consumedAt;

    /** For JPA only. */
    protected ConnectorOAuthState() {
    }

    private ConnectorOAuthState(
            UUID id, String stateHash, UUID agentId, ConnectorProvider provider, String bindingHash,
            String codeVerifierEncrypted, String keyId, Instant createdAt, Instant expiresAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.stateHash = Objects.requireNonNull(stateHash, "stateHash");
        this.agentId = Objects.requireNonNull(agentId, "agentId");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.bindingHash = Objects.requireNonNull(bindingHash, "bindingHash");
        this.codeVerifierEncrypted = Objects.requireNonNull(codeVerifierEncrypted, "codeVerifierEncrypted");
        this.keyId = Objects.requireNonNull(keyId, "keyId");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public static ConnectorOAuthState issue(
            UUID id, String stateHash, UUID agentId, ConnectorProvider provider, String bindingHash,
            String codeVerifierEncrypted, String keyId, Instant createdAt, Instant expiresAt) {
        return new ConnectorOAuthState(id, stateHash, agentId, provider, bindingHash, codeVerifierEncrypted, keyId, createdAt, expiresAt);
    }

    public UUID id() {
        return id;
    }

    public String stateHash() {
        return stateHash;
    }

    public UUID agentId() {
        return agentId;
    }

    public ConnectorProvider provider() {
        return provider;
    }

    public String bindingHash() {
        return bindingHash;
    }

    public String codeVerifierEncrypted() {
        return codeVerifierEncrypted;
    }

    public String keyId() {
        return keyId;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Instant consumedAt() {
        return consumedAt;
    }
}

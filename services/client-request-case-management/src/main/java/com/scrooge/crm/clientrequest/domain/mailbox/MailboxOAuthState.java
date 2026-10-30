package com.scrooge.crm.clientrequest.domain.mailbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One Gmail OAuth handshake, usable once and for a few minutes. */
@Entity
@Table(name = "mailbox_oauth_state")
public class MailboxOAuthState {

    @Id
    private UUID id;

    @Column(name = "state_hash", nullable = false, updatable = false)
    private String stateHash;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "binding_hash", nullable = false, updatable = false)
    private String bindingHash;

    @Column(name = "code_verifier_enc", nullable = false, updatable = false)
    private String codeVerifierEncrypted;

    @Column(name = "key_id", nullable = false, updatable = false)
    private String keyId;

    @Column(nullable = false, updatable = false)
    @Enumerated(EnumType.STRING)
    private MailboxAuthorizationPort.Purpose purpose;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    protected MailboxOAuthState() {
    }

    public MailboxOAuthState(String stateHash, String agentId, String bindingHash, CredentialCipherPort.Encrypted verifier,
                             MailboxAuthorizationPort.Purpose purpose, Instant now, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.stateHash = stateHash;
        this.agentId = agentId;
        this.bindingHash = bindingHash;
        this.purpose = purpose;
        this.codeVerifierEncrypted = verifier.ciphertext();
        this.keyId = verifier.keyId();
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    public String agentId() {
        return agentId;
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
}

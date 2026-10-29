package com.scrooge.crm.clientrequest.domain.mailbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An agent's connection to their own Gmail. The refresh token is only ever held sealed. */
@Entity
@Table(name = "mailbox_connection")
public class MailboxConnection {

    public static final String CONNECTED = "CONNECTED";
    public static final String NEEDS_REAUTH = "NEEDS_REAUTH";

    @Id
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "email_address")
    private String emailAddress;

    @Column(name = "refresh_token_enc", nullable = false)
    private String refreshTokenEncrypted;

    @Column(name = "key_id", nullable = false)
    private String keyId;

    @Column(name = "granted_scopes", nullable = false)
    private String grantedScopes;

    @Column(nullable = false)
    private String status;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    @Column(name = "last_fetched_at")
    private Instant lastFetchedAt;

    @Column(name = "disconnected_at")
    private Instant disconnectedAt;

    protected MailboxConnection() {
    }

    public static MailboxConnection connect(String agentId, String emailAddress, CredentialCipherPort.Encrypted token, String scopes, Instant now) {
        MailboxConnection connection = new MailboxConnection();
        connection.id = UUID.randomUUID();
        connection.agentId = agentId;
        connection.reconnect(emailAddress, token, scopes, now);
        return connection;
    }

    public void reconnect(String emailAddress, CredentialCipherPort.Encrypted token, String scopes, Instant now) {
        this.emailAddress = emailAddress;
        this.refreshTokenEncrypted = token.ciphertext();
        this.keyId = token.keyId();
        this.grantedScopes = scopes;
        this.status = CONNECTED;
        this.connectedAt = now;
    }

    public void rotate(CredentialCipherPort.Encrypted token) {
        this.refreshTokenEncrypted = token.ciphertext();
        this.keyId = token.keyId();
    }

    public void markNeedsReauth() {
        this.status = NEEDS_REAUTH;
    }

    public void recordFetch(Instant now) {
        this.lastFetchedAt = now;
    }

    public void disconnect(Instant now) {
        this.disconnectedAt = now;
    }

    public String agentId() {
        return agentId;
    }

    public String emailAddress() {
        return emailAddress;
    }

    public String refreshTokenEncrypted() {
        return refreshTokenEncrypted;
    }

    public String keyId() {
        return keyId;
    }

    /** Whether Google granted this permission when the agent connected. */
    public boolean hasScope(String scope) {
        return java.util.Arrays.asList(grantedScopes.split(" ")).contains(scope);
    }

    public boolean needsReauth() {
        return NEEDS_REAUTH.equals(status);
    }

    public Instant connectedAt() {
        return connectedAt;
    }

    public Instant lastFetchedAt() {
        return lastFetchedAt;
    }
}

package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.mailbox.CredentialCipherPort;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An agent with their own Fireflies API key. The key is only ever held sealed. */
@Entity
@Table(name = "meeting_source_connection")
public class MeetingSourceConnection {

    @Id
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(nullable = false, updatable = false)
    private String provider;

    @Column(name = "credential_enc", nullable = false)
    private String credentialEncrypted;

    @Column(name = "key_id", nullable = false)
    private String keyId;

    @Column(name = "account_email")
    private String accountEmail;

    @Column(name = "account_name")
    private String accountName;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    @Column(name = "disconnected_at")
    private Instant disconnectedAt;

    protected MeetingSourceConnection() {
    }

    public static MeetingSourceConnection connect(String agentId, CredentialCipherPort.Encrypted key, String accountEmail,
                                                  String accountName, Instant now) {
        MeetingSourceConnection connection = new MeetingSourceConnection();
        connection.id = UUID.randomUUID();
        connection.agentId = agentId;
        connection.provider = CaseMeetingNote.FIREFLIES;
        connection.replace(key, accountEmail, accountName, now);
        return connection;
    }

    public void replace(CredentialCipherPort.Encrypted key, String accountEmail, String accountName, Instant now) {
        this.credentialEncrypted = key.ciphertext();
        this.keyId = key.keyId();
        this.accountEmail = accountEmail;
        this.accountName = accountName;
        this.connectedAt = now;
    }

    public void disconnect(Instant now) {
        this.disconnectedAt = now;
    }

    public String credentialEncrypted() {
        return credentialEncrypted;
    }

    public String keyId() {
        return keyId;
    }

    public String accountEmail() {
        return accountEmail;
    }

    public String accountName() {
        return accountName;
    }

    public Instant connectedAt() {
        return connectedAt;
    }
}

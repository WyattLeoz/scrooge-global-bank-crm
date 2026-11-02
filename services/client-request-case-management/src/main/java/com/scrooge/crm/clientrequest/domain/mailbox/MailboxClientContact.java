package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One of an agent's clients as Client Management last described them to that agent, copied when the agent presses Fetch.
 * Background intake matches senders against this copy, since it has no agent token to ask Client Management with.
 */
@Entity
@Table(name = "mailbox_client_contact")
public class MailboxClientContact {

    @Id
    private UUID id;

    @Column(name = "agent_id", nullable = false, updatable = false)
    private String agentId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private String clientId;

    @Column(name = "client_name")
    private String clientName;

    @Column(nullable = false)
    private String email;

    protected MailboxClientContact() {
    }

    public MailboxClientContact(String agentId, ClientContact client) {
        this.id = UUID.randomUUID();
        this.agentId = agentId;
        this.clientId = client.clientId();
        this.clientName = client.name();
        this.email = client.email();
    }

    public ClientContact contact() {
        return new ClientContact(clientId, clientName, email);
    }
}

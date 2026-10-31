package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.util.List;
import java.util.Optional;

/** The clients the calling agent may act for, from Client Management, read with the agent's own credentials. */
public interface ClientDirectoryPort {

    /** @throws MailboxException.DirectoryUnavailable if Client Management cannot answer */
    List<ClientContact> myClients();

    /**
     * One of the agent's clients, read with the agent's own credentials; empty when Client Management
     * does not let this agent see that client.
     *
     * @throws MailboxException.DirectoryUnavailable if Client Management cannot answer
     */
    Optional<ClientContact> myClient(String clientId);
}

package com.scrooge.crm.clientrequest.domain.mailbox;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import java.util.List;

/** The clients the calling agent may act for, from Client Management, read with the agent's own credentials. */
public interface ClientDirectoryPort {

    /** @throws MailboxException.DirectoryUnavailable if Client Management cannot answer */
    List<ClientContact> myClients();
}

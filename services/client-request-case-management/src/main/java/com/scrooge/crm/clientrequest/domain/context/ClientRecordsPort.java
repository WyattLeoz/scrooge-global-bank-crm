package com.scrooge.crm.clientrequest.domain.context;

import java.time.Instant;
import java.util.UUID;

/** Client Management, read as the signed-in agent so it decides which clients they may see. */
public interface ClientRecordsPort {

    /**
     * The client's profile, accounts and transactions since {@code since}, newest first.
     *
     * @throws ClientRecordsException if the client is not visible to this agent or the service cannot answer
     */
    ClientRecords load(UUID clientId, Instant since);
}

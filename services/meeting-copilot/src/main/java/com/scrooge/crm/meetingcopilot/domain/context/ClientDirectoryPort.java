package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * CRM context for one client, read from the services that own it (client
 * profile and activity, accounts). Bank transactions and external sources
 * are gathered through their own ports in {@code domain/external}, since each
 * has a source-specific step this one does not.
 *
 * <p>Both methods run with the calling Agent's own permissions - the CRM
 * services enforce ownership themselves, so a client the Agent does not own
 * yields nothing rather than a widened read.
 */
public interface ClientDirectoryPort {

    /** Masked, bounded facts about the client; never raw identity data. */
    List<ContextCandidate> gather(UUID clientId);

    /** The client's display name and registered email, or empty if the CRM has no such client for this Agent. */
    Optional<ClientContact> contact(UUID clientId);
}

package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.UUID;

/**
 * Whether the caller may act on a client right now. Integrated mode asks Client Management on
 * every request; demo mode answers from the seed's owners. Fails closed: when the answer can't be
 * had, it throws {@link ClientAccessUnavailableException}, never "allowed".
 */
public interface ClientAccessPort {

    boolean allows(String callerId, UUID clientId, ClientAction action);
}

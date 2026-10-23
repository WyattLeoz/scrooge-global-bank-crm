package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.UUID;

/**
 * The client does not exist <em>or</em> is not the caller's. Both give the same 404 so that an
 * agent cannot discover which client ids exist (spec §21.2 A01).
 */
public class ClientNotFoundException extends RuntimeException {

    public ClientNotFoundException(UUID clientId) {
        super("Client not found or not accessible: " + clientId);
    }
}

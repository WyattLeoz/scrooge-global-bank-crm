package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.UUID;

/** No such callback, or it belongs to another agent's client: 404 either way. */
public class CallbackNotFoundException extends RuntimeException {

    public CallbackNotFoundException(UUID callbackId) {
        super("Callback not found or not accessible: " + callbackId);
    }
}

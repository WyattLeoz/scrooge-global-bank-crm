package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.Objects;

/**
 * The two facts about a client the copilot needs besides the context it
 * gathers: a display name (to title a prep workspace) and the registered
 * email (the only identity external connectors may filter on - invariant 3).
 * Neither is ever placed in model-facing context.
 */
public record ClientContact(String displayName, String email) {

    public ClientContact {
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(email, "email");
    }
}

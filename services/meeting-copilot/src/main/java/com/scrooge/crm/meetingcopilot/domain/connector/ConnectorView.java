package com.scrooge.crm.meetingcopilot.domain.connector;

import java.time.Instant;
import java.util.Objects;

/**
 * How one source looks to one Agent. Nothing secret: no token, no key id, no ciphertext.
 * {@code accountLabel}, {@code connectedAt} and {@code lastUsedAt} are null when not connected or not yet used.
 */
public record ConnectorView(ConnectorProvider provider, State state, String accountLabel, Instant connectedAt, Instant lastUsedAt) {

    public enum State {
        /** This deployment has no OAuth client for the provider, so it cannot be connected here. */
        NOT_CONFIGURED,
        NOT_CONNECTED,
        CONNECTED,
        /** Connected once, but the provider no longer honours the saved permission: the Agent must reconnect. */
        NEEDS_REAUTH
    }

    public ConnectorView {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(state, "state");
    }
}

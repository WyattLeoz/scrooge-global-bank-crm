package com.scrooge.crm.meetingcopilot.domain.connector;

/** Where a stored credential stands. A credential that does not exist is simply "not connected". */
public enum ConnectorStatus {
    /** Usable. */
    CONNECTED,
    /**
     * The provider refused the saved refresh token (revoked by the Agent at the provider, expired, or
     * rotated away). Nothing is read until the Agent reconnects, and the source is reported unavailable
     * rather than empty.
     */
    NEEDS_REAUTH
}

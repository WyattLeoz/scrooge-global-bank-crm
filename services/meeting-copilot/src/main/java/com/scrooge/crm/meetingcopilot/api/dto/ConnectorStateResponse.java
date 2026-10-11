package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorView;
import java.time.Instant;

/**
 * One source as the Agent sees it. Nothing secret by construction: id, a "connected as" label, when it
 * was last used and a status. {@code status} is CONNECTED, NOT_CONNECTED, NEEDS_REAUTH (the provider no
 * longer honours the saved permission: reconnect) or NOT_CONFIGURED (this deployment has no OAuth client
 * for it). {@code revocationConfirmed} is only set on a disconnect response.
 */
public record ConnectorStateResponse(
        String id, boolean connected, String account, Instant lastSyncedAt, String status, Boolean revocationConfirmed) {

    public static ConnectorStateResponse from(ConnectorView view, Boolean revocationConfirmed) {
        return new ConnectorStateResponse(
                view.provider().id(), view.state() == ConnectorView.State.CONNECTED, view.accountLabel(), view.lastUsedAt(),
                view.state().name(), revocationConfirmed);
    }
}

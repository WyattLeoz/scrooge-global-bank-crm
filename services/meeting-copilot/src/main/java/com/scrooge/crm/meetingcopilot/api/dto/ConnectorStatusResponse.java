package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorView;
import java.util.List;

/**
 * How each source looks to the calling Agent - backs the Connectors screen. Per Agent, not per deployment:
 * the same endpoint answers differently for two Agents because each has connected their own accounts. It
 * reports real state (including "needs reconnecting"), never a fake "Connected".
 *
 * <p>{@code gmailEnabled} / {@code calendarEnabled} / {@code zoomEnabled} are kept for older callers and mean
 * "this Agent has this source connected and usable".
 */
public record ConnectorStatusResponse(
        boolean gmailEnabled, boolean calendarEnabled, boolean zoomEnabled, List<ConnectorStateResponse> items) {

    public static ConnectorStatusResponse from(List<ConnectorView> views) {
        return new ConnectorStatusResponse(
                usable(views, ConnectorProvider.GMAIL), usable(views, ConnectorProvider.GOOGLE_CALENDAR),
                usable(views, ConnectorProvider.ZOOM),
                views.stream().map(view -> ConnectorStateResponse.from(view, null)).toList());
    }

    private static boolean usable(List<ConnectorView> views, ConnectorProvider provider) {
        return views.stream().anyMatch(view -> view.provider() == provider && view.state() == ConnectorView.State.CONNECTED);
    }
}

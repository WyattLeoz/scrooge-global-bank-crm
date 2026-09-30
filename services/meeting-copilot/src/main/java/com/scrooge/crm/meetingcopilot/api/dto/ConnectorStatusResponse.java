package com.scrooge.crm.meetingcopilot.api.dto;

/**
 * Whether the live Gmail/Calendar connectors are configured - backs the
 * Connectors settings screen. Reflects real config
 * ({@code crm.copilot.gmail.enabled} / {@code crm.copilot.calendar.enabled}),
 * never a fake "Connected" state: there is no OAuth-connect flow behind this
 * endpoint, only a read of what is already turned on.
 */
public record ConnectorStatusResponse(boolean gmailEnabled, boolean calendarEnabled) {
}

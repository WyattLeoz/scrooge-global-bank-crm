package com.scrooge.crm.meetingcopilot.domain.external;

/**
 * Whether each live external connector is configured - the boolean {@code
 * ExternalContextPort} adapters already gate themselves on
 * ({@code GmailProperties#enabled()}, {@code CalendarProperties#enabled()}),
 * made visible to {@code api} without letting it import
 * {@code infrastructure/config} directly (ArchUnit's api→infrastructure rule).
 * Backs the Connectors settings screen; reports real config, never a fake
 * "connected" state.
 */
public interface ConnectorAvailabilityPort {

    boolean gmailEnabled();

    boolean calendarEnabled();
}

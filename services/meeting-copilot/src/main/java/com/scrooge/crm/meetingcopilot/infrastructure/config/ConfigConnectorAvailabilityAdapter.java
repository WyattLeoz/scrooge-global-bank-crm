package com.scrooge.crm.meetingcopilot.infrastructure.config;

import com.scrooge.crm.meetingcopilot.domain.external.ConnectorAvailabilityPort;
import org.springframework.stereotype.Component;

/**
 * Reads {@link GmailProperties}/{@link CalendarProperties} - the same
 * booleans {@code GoogleGmailExternalContextAdapter}/
 * {@code GoogleCalendarExternalContextAdapter} already gate themselves on -
 * so {@link ConnectorAvailabilityPort} needs no separate configuration
 * source of its own.
 */
@Component
public class ConfigConnectorAvailabilityAdapter implements ConnectorAvailabilityPort {

    private final GmailProperties gmail;
    private final CalendarProperties calendar;

    public ConfigConnectorAvailabilityAdapter(GmailProperties gmail, CalendarProperties calendar) {
        this.gmail = gmail;
        this.calendar = calendar;
    }

    @Override
    public boolean gmailEnabled() {
        return gmail.enabled();
    }

    @Override
    public boolean calendarEnabled() {
        return calendar.enabled();
    }
}

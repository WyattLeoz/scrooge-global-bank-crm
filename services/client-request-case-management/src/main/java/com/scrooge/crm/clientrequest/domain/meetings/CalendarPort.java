package com.scrooge.crm.clientrequest.domain.meetings;

import java.time.Instant;
import java.util.List;

/** The agent's own Google Calendar, read with the access token minted from their Gmail connection. */
public interface CalendarPort {

    /** Asked for with the Gmail permissions at connect; optional, so a Gmail-only grant still connects. */
    String SCOPE = "https://www.googleapis.com/auth/calendar.events.readonly";

    /** False for the seed provider, which needs neither a Google connection nor a token. */
    default boolean needsGoogleAccess() {
        return true;
    }

    /** Events in the window that have the client among their attendees, earliest first. */
    List<CalendarEvent> events(String accessToken, String clientEmail, Instant from, Instant to);

    record CalendarEvent(String id, String title, Instant start, Instant end) {
    }
}

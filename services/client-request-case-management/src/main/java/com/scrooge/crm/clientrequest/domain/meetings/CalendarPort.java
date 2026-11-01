package com.scrooge.crm.clientrequest.domain.meetings;

import java.time.Instant;
import java.util.List;
import java.util.Set;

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

    /**
     * Events in the window that have any of these clients (lower-cased emails) among their attendees, earliest first, each
     * with the clients it has. For the pre-meeting brief and the prompt to debrief after a meeting.
     */
    List<AgendaEvent> agenda(String accessToken, Set<String> clientEmails, Instant from, Instant to);

    record CalendarEvent(String id, String title, Instant start, Instant end) {
    }

    /**
     * {@code clientEmails} are the given client emails among the attendees, lower-cased. {@code meetUrl} is the event's
     * Google Meet link ({@code https://meet.google.com/...}), or null when it has none.
     */
    record AgendaEvent(String id, String title, Instant start, Instant end, Set<String> clientEmails, String meetUrl) {

        public AgendaEvent {
            clientEmails = Set.copyOf(clientEmails);
        }

        public AgendaEvent(String id, String title, Instant start, Instant end, Set<String> clientEmails) {
            this(id, title, start, end, clientEmails, null);
        }
    }
}

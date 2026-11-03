package com.scrooge.crm.clientrequest.domain.memory;

import java.util.Optional;

/**
 * Client Memory's way to the agent's Google Calendar connection, which Case Desk owns and shares with meeting notes. The
 * memory module reaches case code only through ports like this one.
 */
public interface CalendarAccessPort {

    /**
     * A Google access token that holds the Calendar permission, or empty when the calendar provider needs none.
     *
     * @throws com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceException when the agent has not connected one
     *     or Google can't be reached
     */
    Optional<String> calendarAccessToken(String agentId);
}

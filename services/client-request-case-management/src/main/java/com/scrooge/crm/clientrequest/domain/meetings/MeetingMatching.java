package com.scrooge.crm.clientrequest.domain.meetings;

import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.TranscriptSummary;
import java.time.Duration;

/** Whether a Calendar event and a recording are the same meeting. Pure. */
final class MeetingMatching {

    static final Duration START_TOLERANCE = Duration.ofMinutes(15);

    private MeetingMatching() {
    }

    /** The recording names the event, or they start within 15 minutes of each other. */
    static boolean sameMeeting(CalendarEvent event, TranscriptSummary transcript) {
        if (transcript.calendarEventId() != null && transcript.calendarEventId().equals(event.id())) {
            return true;
        }
        return Duration.between(event.start(), transcript.startedAt()).abs().compareTo(START_TOLERANCE) <= 0;
    }
}
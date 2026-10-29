package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.meetings.CalendarPort.CalendarEvent;
import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.TranscriptSummary;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MeetingMatchingTest {

    static final Instant START = Instant.parse("2026-10-03T02:00:00Z");
    static final CalendarEvent EVENT = new CalendarEvent("evt-1", "Call", START, START.plusSeconds(1800));

    private static TranscriptSummary transcript(String calendarId, Instant started) {
        return new TranscriptSummary("t1", "Call", started, 600, null, calendarId);
    }

    @Test
    void theRecordingNamingTheEventMatches() {
        assertThat(MeetingMatching.sameMeeting(EVENT, transcript("evt-1", START.plusSeconds(7200)))).isTrue();
    }

    @Test
    void startingWithinFifteenMinutesMatches() {
        assertThat(MeetingMatching.sameMeeting(EVENT, transcript(null, START.plusSeconds(15 * 60)))).isTrue();
        assertThat(MeetingMatching.sameMeeting(EVENT, transcript("other", START.minusSeconds(10 * 60)))).isTrue();
    }

    @Test
    void anotherEventHoursAwayDoesNotMatch() {
        assertThat(MeetingMatching.sameMeeting(EVENT, transcript("other", START.plusSeconds(16 * 60)))).isFalse();
    }
}
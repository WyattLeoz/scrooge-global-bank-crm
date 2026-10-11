package com.scrooge.crm.meetingcopilot.domain.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What the model is told about its sources. Gmail and Calendar are the only external sources (plus the CRM and
 * transactions), so the model must never be told about, or told it lacks, anything else - a line such as "Zoom
 * notes are not connected" makes it talk about a product that does not exist.
 */
class ChatRequestTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final List<String> TOOLS = List.of("search_crm", "search_transactions", "search_calendar", "search_gmail");

    private final Meeting meeting = Meeting.schedule(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Quarterly review",
            NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);

    @Test
    void theSystemContextNeverMentionsZoomOrDriveWhicheverSourcesAreConnected() {
        // Every one of the 16 combinations of connected tools, including none and all.
        for (int connected = 0; connected < (1 << TOOLS.size()); connected++) {
            List<String> offered = new ArrayList<>();
            for (int i = 0; i < TOOLS.size(); i++) {
                if ((connected & (1 << i)) != 0) {
                    offered.add(TOOLS.get(i));
                }
            }

            assertThat(ChatRequest.formatContext(meeting, offered, NOW)).as("tools %s", offered)
                    .doesNotContainIgnoringCase("zoom")
                    .doesNotContainIgnoringCase("drive")
                    .doesNotContainIgnoringCase("transcript");
        }
    }

    @Test
    void aSourceThatIsNotConnectedIsStillNamedSoTheModelSaysSoInsteadOfGuessing() {
        String context = ChatRequest.formatContext(meeting, List.of("search_crm"), NOW);

        assertThat(context).contains("Not connected").contains("Gmail messages with this client")
                .contains("Google Calendar events with this client").contains("bank transactions");
    }

    @Test
    void theRegenerationContextNeverMentionsThemEither() {
        assertThat(ChatRequest.formatKnownContext(meeting, List.of(), NOW))
                .doesNotContainIgnoringCase("zoom").doesNotContainIgnoringCase("drive");
    }

    // --- today's date: without it the model said "I can't see today's date" and could not tell past from upcoming ---

    private static Meeting meetingAt(Instant start) {
        return Meeting.schedule(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Portfolio review",
                start, start.plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    @Test
    void todaysDateAndTimeAreStatedInSingaporeTimeAsInTheAgentsClock() {
        // 20:40 UTC on the 10th is 04:40 on the 11th in Singapore.
        Instant now = Instant.parse("2026-10-10T20:40:00Z");

        assertThat(ChatRequest.formatContext(meeting, List.of("search_crm"), now)).contains("Today is Sun 11 Oct 2026, 04:40 SGT.");
    }

    @Test
    void theDateRollsOverAtSingaporeMidnightNotAtUtcMidnight() {
        assertThat(ChatRequest.formatContext(meeting, List.of(), Instant.parse("2026-10-10T15:59:00Z")))
                .contains("Today is Sat 10 Oct 2026, 23:59 SGT.");
        assertThat(ChatRequest.formatContext(meeting, List.of(), Instant.parse("2026-10-10T16:00:00Z")))
                .contains("Today is Sun 11 Oct 2026, 00:00 SGT.");
    }

    @Test
    void aScheduledMeetingIsGivenInTheSameFormAsTodaySoPastAndUpcomingIsAComparison() {
        Meeting monday = meetingAt(Instant.parse("2026-10-12T02:00:00Z"));

        String context = ChatRequest.formatContext(monday, List.of(), Instant.parse("2026-10-10T20:40:00Z"));

        assertThat(context).contains("scheduled for Mon 12 Oct 2026, 10:00 SGT").doesNotContain("2026-10-12T02:00:00Z");
    }

    @Test
    void aPrepWorkspaceHasNoMeetingTimeButStillKnowsToday() {
        Meeting prep = Meeting.openPrep(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Meeting prep - Amelia Tan", NOW);

        String context = ChatRequest.formatContext(prep, List.of(), Instant.parse("2026-10-10T20:40:00Z"));

        assertThat(context).contains("no meeting is scheduled yet").contains("Today is Sun 11 Oct 2026, 04:40 SGT.");
    }

    @Test
    void theRegenerationContextStatesTodayAndWhenTheMeetingIsToo() {
        Meeting monday = meetingAt(Instant.parse("2026-10-12T02:00:00Z"));

        String context = ChatRequest.formatKnownContext(monday, List.of(), Instant.parse("2026-10-10T20:40:00Z"));

        assertThat(context).contains("Today is Sun 11 Oct 2026, 04:40 SGT.").contains("scheduled for Mon 12 Oct 2026, 10:00 SGT");
    }

    @Test
    void aMissingClockReadingIsRefusedRatherThanPrintedAsNothing() {
        assertThatThrownBy(() -> ChatRequest.formatContext(meeting, List.of(), null)).isInstanceOf(NullPointerException.class);
    }
}

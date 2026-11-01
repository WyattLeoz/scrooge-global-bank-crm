package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Transcript;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SeedMeetingsAdapterTest {

    static final Instant NOW = Instant.parse("2026-10-10T04:30:00Z");
    final SeedMeetingsAdapter seed = new SeedMeetingsAdapter(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theDemoClientsHaveRecentMeetingsWithoutAnyKey() {
        assertThat(seed.needsKey()).isFalse();
        assertThat(seed.transcripts(null, "jane.tan@example.com", NOW.minusSeconds(30L * 86400), NOW)).hasSize(1);
        assertThat(seed.transcripts(null, "bala.kumar@example.com", NOW.minusSeconds(30L * 86400), NOW)).hasSize(1);
        assertThat(seed.transcripts(null, "chen.wei@example.com", NOW.minusSeconds(30L * 86400), NOW)).hasSize(1);
        assertThat(seed.transcripts(null, "nobody@example.com", NOW.minusSeconds(30L * 86400), NOW)).isEmpty();
    }

    @Test
    void aTranscriptListsTheClientAndAgentAsParticipants() {
        Transcript transcript = seed.transcript(null, "seed-jane-double-charge");

        assertThat(transcript.participants()).contains("jane.tan@example.com", "rm@example.com");
        assertThat(transcript.sentences()).isNotEmpty();
    }

    @Test
    void theAgentIsARelationshipManager() {
        assertThat(seed.account(null).name()).isEqualTo("Relationship Manager");
        assertThat(seed.account(null).email()).isEqualTo("rm@example.com");
    }

    @Test
    void exampleMeetingsHaveNoRecordingPageToOpen() {
        var found = seed.transcripts(null, "jane.tan@example.com", NOW.minusSeconds(30L * 86400), NOW);

        assertThat(found).isNotEmpty().allSatisfy(t -> assertThat(t.url()).isNull());
        assertThat(seed.transcript(null, "seed-jane-double-charge").summary().url()).isNull();
    }

    @Test
    void calendarShowsPastAndUpcomingEvents() {
        var events = seed.events(null, "jane.tan@example.com", NOW.minusSeconds(30L * 86400), NOW.plusSeconds(14L * 86400));

        assertThat(events).hasSize(2);
        assertThat(events.getLast().start()).isAfter(NOW);
    }

    @Test
    void theAgendaGivesSeedClientsTheirMeetingsAndMakesSomeUpForOthers() {
        var agenda = seed.agenda(null, Set.of("jane.tan@example.com", "zed@example.com", "amy@example.com", "bob@example.com", "cat@example.com"),
            NOW.minusSeconds(2L * 86400), NOW.plusSeconds(7L * 86400));

        assertThat(agenda).filteredOn(e -> e.clientEmails().contains("jane.tan@example.com")).hasSize(1);
        assertThat(agenda).filteredOn(e -> e.clientEmails().contains("amy@example.com")).singleElement()
            .satisfies(e -> assertThat(e.start()).isEqualTo(Instant.parse("2026-10-11T02:00:00Z")));
        assertThat(agenda).filteredOn(e -> e.clientEmails().contains("bob@example.com")).singleElement()
            .satisfies(e -> assertThat(e.end()).isBefore(NOW));
        assertThat(agenda).filteredOn(e -> e.clientEmails().contains("cat@example.com")).hasSize(1);
        assertThat(agenda).filteredOn(e -> e.clientEmails().contains("zed@example.com")).isEmpty();
        assertThat(agenda).extracting(e -> e.start()).isSorted();
    }
}
